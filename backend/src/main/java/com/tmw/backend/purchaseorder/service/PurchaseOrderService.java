package com.tmw.backend.purchaseorder.service;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.allocation.api.CapacitySnapshot;
import com.tmw.backend.audit.api.AuditContextHolder;
import com.tmw.backend.audit.api.AuditSnapshotProvider;
import com.tmw.backend.audit.api.Audited;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.common.etag.IfMatchContext;
import com.tmw.backend.common.pagination.CursorCodec;
import com.tmw.backend.common.pagination.CursorResponse;
import com.tmw.backend.masterdata.api.SupplierApi;
import com.tmw.backend.purchaseorder.PoStatus;
import com.tmw.backend.purchaseorder.api.PoLineCandidateInfo;
import com.tmw.backend.purchaseorder.api.PurchaseOrderApi;
import com.tmw.backend.purchaseorder.api.PurchaseOrderInfo;
import com.tmw.backend.purchaseorder.api.PurchaseOrderLineCreated;
import com.tmw.backend.purchaseorder.api.PurchaseOrderLineInfo;
import com.tmw.backend.purchaseorder.dto.CreatePurchaseOrderRequest;
import com.tmw.backend.purchaseorder.dto.PurchaseOrderLineRequest;
import com.tmw.backend.purchaseorder.dto.PurchaseOrderResponse;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.repository.PurchaseOrderRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PurchaseOrderService implements PurchaseOrderApi {

    private static final Sort ORDER = Sort.by(Sort.Direction.DESC, "createdAt", "id");

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final SupplierApi supplierApi;
    private final CapacityAllocationService capacityAllocationService;
    private final ApplicationEventPublisher eventPublisher;
    private final AuditSnapshotProvider snapshotMapper;

    public record VersionedPoResponse(PurchaseOrderResponse body, Long version) {
        public UUID id() {
            return body != null ? body.id() : null;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsById(UUID purchaseOrderId) {
        return purchaseOrderRepository.existsById(purchaseOrderId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PurchaseOrderInfo> findById(UUID purchaseOrderId) {
        return purchaseOrderRepository.findById(purchaseOrderId)
                .map(po -> new PurchaseOrderInfo(
                        po.getId(),
                        po.getPoNumber(),
                        po.getCurrency().name()
                ));
    }

    @Override
    @Transactional(readOnly = true)
    public List<PurchaseOrderLineInfo> findLinesByIds(Collection<UUID> lineIds) {
        if (lineIds == null || lineIds.isEmpty()) {
            return List.of();
        }
        return purchaseOrderRepository.findLinesWithPoByIds(lineIds).stream()
                .map(line -> new PurchaseOrderLineInfo(
                        line.getId(),
                        line.getPurchaseOrder().getId(),
                        line.getUnitPrice(),
                        line.getOrderedQty(),
                        line.getPurchaseOrder().getCurrency() != null
                                ? line.getPurchaseOrder().getCurrency().name()
                                : null,
                        line.getVatRate(),
                        line.getItemCategory()
                ))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<PoLineCandidateInfo> searchOpenCandidates(
            UUID poIdRef,
            String poNumberRef,
            UUID poLineHint,
            UUID supplierId,
            String itemCode,
            LocalDate orderDateFrom,
            LocalDate orderDateTo,
            int limit
    ) {
        return purchaseOrderRepository.searchOpenCandidates(
                poIdRef,
                poNumberRef,
                poLineHint,
                supplierId,
                itemCode,
                orderDateFrom,
                orderDateTo,
                PageRequest.of(0, limit)
        );
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PoLineCandidateInfo> findExhaustedCandidate(
            UUID poIdRef, UUID poLineHint, UUID supplierId, String itemCode
    ) {
        return purchaseOrderRepository.searchExhaustedCandidates(
                poIdRef, poLineHint, supplierId, itemCode, PageRequest.of(0, 1)
        ).stream().findFirst();
    }

    @Transactional
    public PurchaseOrder createOrder(PurchaseOrder po) {
        PurchaseOrder savedPo = purchaseOrderRepository.saveAndFlush(po);

        for (PurchaseOrderLine line : savedPo.getLines()) {
            eventPublisher.publishEvent(new PurchaseOrderLineCreated(
                    savedPo.getId(),
                    line.getId(),
                    line.getOrderedQty(),
                    line.getLineAmount()
            ));
        }

        return savedPo;
    }

    @Transactional
    @Audited(action = "CREATE", entityType = "PURCHASE_ORDER")
    public VersionedPoResponse createWithVersion(CreatePurchaseOrderRequest request) {
        return createInternal(request);
    }

    @Transactional
    @Audited(action = "CREATE", entityType = "PURCHASE_ORDER")
    public PurchaseOrderResponse create(CreatePurchaseOrderRequest request) {
        return createInternal(request).body();
    }

    @Transactional(readOnly = true)
    public CursorResponse<PurchaseOrderResponse> list(
            UUID supplierId,
            PoStatus status,
            String poNumber,
            Integer limit,
            String cursor
    ) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        Specification<PurchaseOrder> spec = (root, query, cb) -> cb.conjunction();

        if (supplierId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("supplierId"), supplierId));
        }
        if (status != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("status"), status));
        }
        if (poNumber != null && !poNumber.isBlank()) {
            String pattern = "%" + poNumber.trim().toUpperCase(Locale.ROOT) + "%";
            spec = spec.and((root, query, cb) -> cb.like(cb.upper(root.get("poNumber")), pattern));
        }
        if (cursor != null && !cursor.isBlank()) {
            CursorCodec.CompositeCursor c = CursorCodec.decodeCompositeCursor(cursor);
            spec = spec.and((root, query, cb) -> cb.or(
                    cb.lessThan(root.get("createdAt"), c.timestamp()),
                    cb.and(
                            cb.equal(root.get("createdAt"), c.timestamp()),
                            cb.lessThan(root.get("id"), c.id())
                    )
            ));
        }

        List<PurchaseOrder> rows = purchaseOrderRepository.findBy(
                spec,
                q -> q.sortBy(ORDER).limit(normalizedLimit + 1).all()
        );

        List<PurchaseOrderResponse> dtoRows = rows.stream()
                .map(PurchaseOrderResponse::summaryFrom)
                .toList();

        return CursorResponse.of(
                dtoRows,
                normalizedLimit,
                item -> CursorCodec.encodeCompositeCursor(item.createdAt(), item.id())
        );
    }

    @Transactional(readOnly = true)
    public VersionedPoResponse getWithVersion(UUID poId) {
        PurchaseOrder po = purchaseOrderRepository.findWithLinesById(poId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy đơn đặt hàng: " + poId
                ));

        Map<UUID, CapacitySnapshot> capacityMap = loadCapacityMap(po.getLines());
        return new VersionedPoResponse(PurchaseOrderResponse.from(po, capacityMap), po.getVersion());
    }

    @Transactional(readOnly = true)
    public PurchaseOrderResponse getById(UUID poId) {
        return getWithVersion(poId).body();
    }

    @Transactional(readOnly = true)
    public CapacitySnapshot getLineCapacity(UUID poId, UUID lineId) {
        PurchaseOrder po = purchaseOrderRepository.findWithLinesById(poId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy đơn đặt hàng: " + poId
                ));

        boolean lineBelongsToPo = po.getLines().stream().anyMatch(l -> l.getId().equals(lineId));
        if (!lineBelongsToPo) {
            throw new BusinessException(
                    ErrorCode.NOT_FOUND,
                    "Không tìm thấy dòng " + lineId + " thuộc đơn đặt hàng " + poId
            );
        }

        return capacityAllocationService.getSnapshot(lineId);
    }

    @Transactional
    @Audited(action = "VOID", entityType = "PURCHASE_ORDER", entityId = "#poId")
    public VersionedPoResponse closeWithVersion(UUID poId) {
        return closeInternal(poId);
    }

    @Transactional
    @Audited(action = "VOID", entityType = "PURCHASE_ORDER", entityId = "#poId")
    public PurchaseOrderResponse close(UUID poId) {
        return closeInternal(poId).body();
    }

    private VersionedPoResponse createInternal(CreatePurchaseOrderRequest request) {
        String normalizedPoNumber = request.poNumber().trim().toUpperCase(Locale.ROOT);
        if (purchaseOrderRepository.existsByPoNumberIgnoreCase(normalizedPoNumber)) {
            throw new BusinessException(
                    ErrorCode.DUPLICATE_RESOURCE,
                    "Số đơn đặt hàng đã tồn tại: " + normalizedPoNumber
            );
        }

        if (!supplierApi.existsById(request.supplierId())) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND,
                    "Không tìm thấy nhà cung cấp: " + request.supplierId()
            );
        }

        PurchaseOrder po = new PurchaseOrder(
                normalizedPoNumber,
                request.supplierId(),
                request.orderDate(),
                request.currency()
        );

        for (PurchaseOrderLineRequest lineReq : request.lines()) {
            PurchaseOrderLine line = new PurchaseOrderLine(
                    lineReq.lineNo(),
                    lineReq.itemCode(),
                    lineReq.description(),
                    lineReq.orderedQty(),
                    lineReq.unitPrice(),
                    lineReq.vatRate(),
                    lineReq.itemCategory()
            );
            po.addLine(line);
        }

        PurchaseOrder saved = createOrder(po);
        Map<UUID, CapacitySnapshot> capacityMap = loadCapacityMap(saved.getLines());
        return new VersionedPoResponse(PurchaseOrderResponse.from(saved, capacityMap), saved.getVersion());
    }

    private VersionedPoResponse closeInternal(UUID poId) {
        PurchaseOrder po = purchaseOrderRepository.findWithLinesById(poId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy đơn đặt hàng: " + poId
                ));

        IfMatchContext.verifyVersion(po.getVersion());

        if (po.getStatus() == PoStatus.CLOSED) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Đơn đặt hàng " + po.getPoNumber() + " đã ở trạng thái CLOSED"
            );
        }

        Map<UUID, CapacitySnapshot> beforeCapacityMap = loadCapacityMap(po.getLines());
        AuditContextHolder.setManualBeforeSnapshot(
                snapshotMapper.toSnapshotMap(PurchaseOrderResponse.from(po, beforeCapacityMap))
        );

        po.changeStatus(PoStatus.CLOSED);
        PurchaseOrder saved = purchaseOrderRepository.saveAndFlush(po);
        Map<UUID, CapacitySnapshot> afterCapacityMap = loadCapacityMap(saved.getLines());
        return new VersionedPoResponse(PurchaseOrderResponse.from(saved, afterCapacityMap), saved.getVersion());
    }

    private Map<UUID, CapacitySnapshot> loadCapacityMap(List<PurchaseOrderLine> lines) {
        List<UUID> lineIds = lines.stream().map(PurchaseOrderLine::getId).toList();
        if (lineIds.isEmpty()) {
            return Map.of();
        }
        return capacityAllocationService.getSnapshots(lineIds);
    }
}