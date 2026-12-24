package com.tmw.backend.goodsreceipt.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.audit.api.Audited;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.common.pagination.CursorCodec;
import com.tmw.backend.common.pagination.CursorResponse;
import com.tmw.backend.goodsreceipt.api.GoodsReceiptCreatedEvent;
import com.tmw.backend.goodsreceipt.dto.CreateGoodsReceiptRequest;
import com.tmw.backend.goodsreceipt.dto.GoodsReceiptLineRequest;
import com.tmw.backend.goodsreceipt.dto.GoodsReceiptResponse;
import com.tmw.backend.goodsreceipt.entity.GoodsReceipt;
import com.tmw.backend.goodsreceipt.entity.GoodsReceiptLine;
import com.tmw.backend.goodsreceipt.repository.GoodsReceiptRepository;
import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.purchaseorder.api.PurchaseOrderApi;
import com.tmw.backend.purchaseorder.api.PurchaseOrderLineInfo;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class GoodsReceiptService {

    private static final Sort ORDER = Sort.by(Sort.Direction.ASC, "createdAt", "id");

    private final GoodsReceiptRepository goodsReceiptRepository;
    private final PurchaseOrderApi purchaseOrderApi;
    private final CapacityAllocationService capacityAllocationService;
    private final ApplicationEventPublisher eventPublisher;     
        
    @Transactional
    @Audited(action = "CREATE", entityType = "GOODS_RECEIPT")
    public GoodsReceiptResponse create(CreateGoodsReceiptRequest request) {
        String normalizedGrnNumber = request.grnNumber().trim().toUpperCase(Locale.ROOT);
        if (goodsReceiptRepository.existsByGrnNumberIgnoreCase(normalizedGrnNumber)) {
            throw new BusinessException(
                    ErrorCode.DUPLICATE_RESOURCE,
                    "Số phiếu nhập kho đã tồn tại: " + normalizedGrnNumber
            );
        }

        if (!purchaseOrderApi.existsById(request.purchaseOrderId())) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND,
                    "Không tìm thấy đơn đặt hàng: " + request.purchaseOrderId()
            );
        }

        Set<UUID> requestedPoLineIds = request.lines().stream()
                .map(GoodsReceiptLineRequest::poLineId)
                .collect(Collectors.toSet());

        Map<UUID, PurchaseOrderLineInfo> poLinesById = purchaseOrderApi
                .findLinesByIds(requestedPoLineIds)
                .stream()
                .collect(Collectors.toMap(PurchaseOrderLineInfo::id, Function.identity()));

        GoodsReceipt grn = new GoodsReceipt(
                normalizedGrnNumber,
                request.purchaseOrderId(),
                request.receivedDate(),
                request.notes(),
                resolveCurrentUserId()
        );

        for (GoodsReceiptLineRequest lineReq : request.lines()) {
            PurchaseOrderLineInfo poLine = poLinesById.get(lineReq.poLineId());
            if (poLine == null) {
                throw new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy dòng đơn đặt hàng (po_line_id): " + lineReq.poLineId()
                );
            }

            // Kiểm tra bất biến dòng GRN thuộc đúng PurchaseOrder của phiếu nhập kho
            GoodsReceiptLine grnLine = new GoodsReceiptLine(
                    lineReq.poLineId(),
                    lineReq.receivedQty(),
                    lineReq.notes()
            );
            grn.addLine(grnLine, poLine.purchaseOrderId());
        }

        GoodsReceipt saved = goodsReceiptRepository.saveAndFlush(grn);

        // Cộng dồn received_qty và received_amount sang BE-3 trong cùng transaction
        for (GoodsReceiptLine savedLine : saved.getLines()) {
            PurchaseOrderLineInfo poLine = poLinesById.get(savedLine.getPoLineId());
            BigDecimal receivedAmount = savedLine.getReceivedQty()
                    .multiply(poLine.unitPrice())
                    .setScale(4, RoundingMode.HALF_UP);
            capacityAllocationService.addReceived(
                    savedLine.getPoLineId(),
                    savedLine.getReceivedQty(),
                    receivedAmount
            );
        }
        List<UUID> receivedPoLineIds = saved.getLines().stream()
                .map(GoodsReceiptLine::getPoLineId)
                .distinct()
                .toList();
        eventPublisher.publishEvent(new GoodsReceiptCreatedEvent(
                saved.getId(),
                saved.getPurchaseOrderId(),
                receivedPoLineIds,
                java.time.Instant.now()
        ));
        return GoodsReceiptResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public CursorResponse<GoodsReceiptResponse> list(
            UUID purchaseOrderId,
            String grnNumber,
            Integer limit,
            String cursor
    ) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        Specification<GoodsReceipt> spec = (root, query, cb) -> cb.conjunction();

        if (purchaseOrderId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("purchaseOrderId"), purchaseOrderId));
        }
        if (grnNumber != null && !grnNumber.isBlank()) {
            String pattern = "%" + grnNumber.trim().toUpperCase(Locale.ROOT) + "%";
            spec = spec.and((root, query, cb) -> cb.like(cb.upper(root.get("grnNumber")), pattern));
        }
        if (cursor != null && !cursor.isBlank()) {
            CursorCodec.CompositeCursor c = CursorCodec.decodeCompositeCursor(cursor);
            spec = spec.and((root, query, cb) -> cb.or(
                    cb.greaterThan(root.get("createdAt"), c.timestamp()),
                    cb.and(
                            cb.equal(root.get("createdAt"), c.timestamp()),
                            cb.greaterThan(root.get("id"), c.id())
                    )
            ));
        }

        List<GoodsReceipt> rows = goodsReceiptRepository.findBy(
                spec,
                q -> q.sortBy(ORDER).limit(normalizedLimit + 1).all()
        );

        List<GoodsReceiptResponse> dtoRows = rows.stream()
                .map(GoodsReceiptResponse::summaryFrom)
                .toList();

        return CursorResponse.of(
                dtoRows,
                normalizedLimit,
                item -> CursorCodec.encodeCompositeCursor(item.createdAt(), item.id())
        );
    }

    @Transactional(readOnly = true)
    public GoodsReceiptResponse getById(UUID grnId) {
        GoodsReceipt grn = goodsReceiptRepository.findWithLinesById(grnId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy phiếu nhập kho: " + grnId
                ));
        return GoodsReceiptResponse.from(grn);
    }

    private UUID resolveCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
            return user.id();
        }
        return null;
    }
}