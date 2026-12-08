package com.tmw.backend.matching.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.allocation.api.AllocationCapacityExceededException;
import com.tmw.backend.allocation.api.AllocationLineRequest;
import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.audit.api.AuditContextHolder;
import com.tmw.backend.audit.api.Audited;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.common.etag.IfMatchContext;
import com.tmw.backend.common.pagination.CursorCodec;
import com.tmw.backend.common.pagination.CursorResponse;
import com.tmw.backend.common.pagination.PageMeta;
import com.tmw.backend.goodsreceipt.entity.GoodsReceipt;
import com.tmw.backend.goodsreceipt.entity.GoodsReceiptLine;
import com.tmw.backend.goodsreceipt.repository.GoodsReceiptRepository;
import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.matching.api.AllocationState;
import com.tmw.backend.matching.api.MatchLifecycleApi;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.matching.api.MatchSource;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.matching.api.MatchType;
import com.tmw.backend.matching.dto.CancelMatchRequest;
import com.tmw.backend.matching.dto.ManualMatchRequest;
import com.tmw.backend.matching.dto.ManualMatchRequest.ManualAllocationLineRequest;
import com.tmw.backend.matching.dto.MatchProposalResponse;
import com.tmw.backend.matching.entity.Match;
import com.tmw.backend.matching.entity.MatchLine;
import com.tmw.backend.matching.repository.ManualMatchQueryRepository;
import com.tmw.backend.matching.repository.MatchProposalRepository;
import com.tmw.backend.matching.variance.VarianceCalculator;
import com.tmw.backend.matching.variance.VarianceResult;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.repository.PurchaseOrderRepository;

import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;

/**
 * Service owned by BE-6 for Phase 3 manual matching and cancellation workflows:
 * - POST /api/matches (source = MANUAL, reserves PO capacity in ascending po_line_id order)
 * - GET /api/matches (filter by status, invoice_id, cursor pagination)
 * - GET /api/matches/{matchId} (with ETag)
 * - POST /api/matches/{matchId}/cancel (If-Match, releases PO capacity to RELEASED, resets Invoice to RECEIVED)
 */
@Service
@RequiredArgsConstructor
public class ManualMatchService {

    private static final Sort LIST_ORDER = Sort.by(Sort.Direction.ASC, "createdAt", "id");
    private static final BigDecimal AMOUNT_ROUNDING_TOLERANCE = new BigDecimal("0.0100");
    private static final String DEFAULT_CANCEL_REASON = "Hủy đề xuất đối chiếu theo yêu cầu người dùng";

    private final MatchProposalRepository matchProposalRepository;
    private final ManualMatchQueryRepository manualMatchQueryRepository;
    private final InvoiceRepository invoiceRepository;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final GoodsReceiptRepository goodsReceiptRepository;
    private final CapacityAllocationService capacityAllocationService;
    private final MatchLifecycleApi matchLifecycleApi;
    private final VarianceCalculator varianceCalculator;

    @Transactional(rollbackFor = Exception.class)
    @Audited(action = "CREATE", entityType = "MATCH")
    public MatchProposalResponse createManualMatch(ManualMatchRequest request) {
        if (request == null || request.invoiceId() == null || request.allocations() == null || request.allocations().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Dữ liệu tạo đối chiếu thủ công không hợp lệ");
        }

        UUID actorId = requireCurrentUserId();

        Invoice invoice = invoiceRepository.findWithLinesById(request.invoiceId())
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy hóa đơn: " + request.invoiceId()
                ));

        validateInvoiceEligibility(invoice);

        Map<UUID, InvoiceLine> invoiceLinesById = invoice.getLines().stream()
                .collect(Collectors.toMap(InvoiceLine::getId, Function.identity()));

        Set<UUID> poLineIds = new HashSet<>();
        Set<String> seenPairs = new HashSet<>();
        Map<UUID, BigDecimal> requestedQtyPerInvoiceLine = new HashMap<>();

        for (ManualAllocationLineRequest alloc : request.allocations()) {
            InvoiceLine invLine = invoiceLinesById.get(alloc.invoiceLineId());
            if (invLine == null) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR,
                        "Dòng hóa đơn (invoice_line_id=" + alloc.invoiceLineId() + ") không thuộc hóa đơn " + invoice.getId()
                );
            }
            String pairKey = alloc.invoiceLineId() + ":" + alloc.poLineId();
            if (!seenPairs.add(pairKey)) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR,
                        String.format("Trùng cặp phân bổ (invoice_line_id=%s, po_line_id=%s)", alloc.invoiceLineId(), alloc.poLineId())
                );
            }
            if (alloc.qty() == null || alloc.qty().signum() <= 0) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Số lượng phân bổ (qty) phải lớn hơn 0");
            }
            BigDecimal normQty = alloc.qty().setScale(4, RoundingMode.HALF_UP);
            requestedQtyPerInvoiceLine.merge(alloc.invoiceLineId(), normQty, BigDecimal::add);
            poLineIds.add(alloc.poLineId());
        }

        for (Map.Entry<UUID, BigDecimal> entry : requestedQtyPerInvoiceLine.entrySet()) {
            InvoiceLine invLine = invoiceLinesById.get(entry.getKey());
            BigDecimal remainingOnInvLine = invLine.getUnmatchedQty();
            if (entry.getValue().compareTo(remainingOnInvLine) > 0) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR,
                        String.format(
                                "Tổng số lượng ghép (%s) vượt quá số lượng chưa đối chiếu (%s) của dòng hóa đơn %s",
                                entry.getValue().toPlainString(),
                                remainingOnInvLine.toPlainString(),
                                invLine.getId()
                        )
                );
            }
        }

        Map<UUID, PurchaseOrderLine> poLinesById = purchaseOrderRepository.findLinesWithPoByIds(poLineIds).stream()
                .collect(Collectors.toMap(PurchaseOrderLine::getId, Function.identity()));

        for (UUID poLineId : poLineIds) {
            if (!poLinesById.containsKey(poLineId)) {
                throw new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy dòng đơn đặt hàng (po_line_id): " + poLineId
                );
            }
        }

        Map<UUID, GoodsReceiptLine> grnLinesById = loadReferencedGrnLines(request.allocations(), poLinesById);

        boolean defaultRequireGrn = Boolean.TRUE.equals(request.requireGrn());
        List<AllocationLineRequest> batchReserveItems = new ArrayList<>(request.allocations().size());
        Match match = new Match(
                invoice.getId(),
                MatchSource.MANUAL,
                null,
                BigDecimal.ONE,
                actorId
        );

        for (ManualAllocationLineRequest alloc : request.allocations()) {
            InvoiceLine invLine = invoiceLinesById.get(alloc.invoiceLineId());
            PurchaseOrderLine poLine = poLinesById.get(alloc.poLineId());
            PurchaseOrder po = poLine.getPurchaseOrder();
            CurrencyCode poCurrency = CurrencyCode.valueOf(po.getCurrency().name());

            GoodsReceiptLine grnLine = null;
            if (alloc.grnLineId() != null) {
                grnLine = grnLinesById.get(alloc.grnLineId());
                if (grnLine == null) {
                    throw new BusinessException(
                            ErrorCode.NOT_FOUND,
                            "Không tìm thấy dòng phiếu nhập kho (grn_line_id): " + alloc.grnLineId()
                    );
                }
                if (!poLine.getId().equals(grnLine.getPoLineId())) {
                    throw new BusinessException(
                            ErrorCode.VALIDATION_ERROR,
                            String.format("Dòng GRN %s không thuộc dòng PO %s", alloc.grnLineId(), poLine.getId())
                    );
                }
            }

            BigDecimal normQty = alloc.qty().setScale(4, RoundingMode.HALF_UP);
            MatchType matchType = alloc.grnLineId() != null ? MatchType.THREE_WAY : MatchType.TWO_WAY;

            MatchLine matchLine = new MatchLine(
                    invLine.getId(),
                    po.getId(),
                    poLine.getId(),
                    alloc.grnLineId(),
                    matchType,
                    normQty,
                    invLine.getUnitPrice(),
                    poLine.getUnitPrice()
            );

            if (alloc.amount() != null) {
                BigDecimal submittedAmount = alloc.amount().setScale(4, RoundingMode.HALF_UP);
                if (submittedAmount.subtract(matchLine.getMatchedAmount()).abs().compareTo(AMOUNT_ROUNDING_TOLERANCE) > 0) {
                    throw new BusinessException(
                            ErrorCode.VALIDATION_ERROR,
                            String.format(
                                    "Giá trị phân bổ amount (%s) không khớp với qty * unit_price (%s) cho dòng hóa đơn %s",
                                    submittedAmount.toPlainString(),
                                    matchLine.getMatchedAmount().toPlainString(),
                                    invLine.getId()
                            )
                    );
                }
            }

            BigDecimal referenceQty = grnLine != null ? grnLine.getReceivedQty() : poLine.getOrderedQty();
            VarianceResult variance = varianceCalculator.calculate(
                    normQty,
                    referenceQty,
                    invLine.getUnitPrice(),
                    poLine.getUnitPrice(),
                    invoice.getCurrency(),
                    poCurrency
            );
            boolean exactPriceAndQty = variance.priceVariance().signum() == 0 && variance.qtyVariance().signum() <= 0;
            matchLine.applyVariance(variance, exactPriceAndQty);
            matchLine.assignConfidenceScore(BigDecimal.ONE);
            match.addLine(matchLine);

            boolean lineRequireGrn = defaultRequireGrn || alloc.grnLineId() != null;
            batchReserveItems.add(new AllocationLineRequest(
                    poLine.getId(),
                    matchLine.getMatchedQty(),
                    matchLine.getMatchedAmount(),
                    lineRequireGrn
            ));
        }

        // Giữ chỗ hạn mức qua BE-3 theo thứ tự po_line_id tăng dần (chống deadlock)
        List<AllocationLineRequest> orderedReserveItems = batchReserveItems.stream()
                .sorted(Comparator.comparing(AllocationLineRequest::poLineId))
                .toList();
        try {
            capacityAllocationService.reserveBatch(orderedReserveItems);
        } catch (AllocationCapacityExceededException ex) {
            throw BusinessException.capacityExceeded(ex.getMessage(), ex.getCurrentCapacity());
        }

        match.markReserved();

        for (Map.Entry<UUID, BigDecimal> entry : requestedQtyPerInvoiceLine.entrySet()) {
            invoiceLinesById.get(entry.getKey()).addMatchedQty(entry.getValue());
        }
        invoiceRepository.saveAndFlush(invoice);

        Match saved = matchProposalRepository.saveAndFlush(match);

        // Đồng bộ trạng thái hóa đơn sang MATCHED trong cùng transaction
        matchLifecycleApi.markProposed(saved.getId());

        Match reloaded = matchProposalRepository.findWithLinesById(saved.getId()).orElse(saved);
        return MatchProposalResponse.from(reloaded.toProposal());
    }

    @Transactional(readOnly = true)
    public CursorResponse<MatchProposalResponse> list(
            MatchStatus status,
            UUID invoiceId,
            Integer limit,
            String cursor
    ) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        CursorCodec.CompositeCursor decoded = CursorCodec.decodeCompositeCursor(cursor);

        Specification<Match> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (invoiceId != null) {
                predicates.add(cb.equal(root.get("invoiceId"), invoiceId));
            }
            if (decoded != null) {
                Predicate afterTimestamp = cb.greaterThan(root.get("createdAt"), decoded.timestamp());
                Predicate sameTimestampAfterId = cb.and(
                        cb.equal(root.get("createdAt"), decoded.timestamp()),
                        cb.greaterThan(root.get("id"), decoded.id())
                );
                predicates.add(cb.or(afterTimestamp, sameTimestampAfterId));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        List<Match> rows = manualMatchQueryRepository.findBy(
                spec,
                q -> q.sortBy(LIST_ORDER).limit(normalizedLimit + 1).all()
        );

        boolean hasNext = rows.size() > normalizedLimit;
        List<Match> pageEntities = hasNext ? rows.subList(0, normalizedLimit) : rows;
        String nextCursor = null;
        if (hasNext && !pageEntities.isEmpty()) {
            Match last = pageEntities.get(pageEntities.size() - 1);
            nextCursor = CursorCodec.encodeCompositeCursor(last.getCreatedAt(), last.getId());
        }

        List<MatchProposalResponse> data = pageEntities.stream()
                .map(match -> MatchProposalResponse.from(match.toProposal()))
                .toList();

        PageMeta meta = PageMeta.builder()
                .nextCursor(nextCursor)
                .hasNext(hasNext)
                .limit(normalizedLimit)
                .build();

        return new CursorResponse<>(data, meta);
    }

    @Transactional(readOnly = true)
    public MatchProposalResponse getById(UUID matchId) {
        if (matchId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "matchId không được để trống");
        }
        Match match = matchProposalRepository.findWithLinesById(matchId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy đề xuất đối chiếu (Match): " + matchId
                ));
        return MatchProposalResponse.from(match.toProposal());
    }

    @Transactional(rollbackFor = Exception.class)
    @Audited(action = "CANCEL", entityType = "MATCH", entityId = "#matchId")
    public MatchProposalResponse cancelMatch(UUID matchId, CancelMatchRequest request) {
        if (matchId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "matchId không được để trống");
        }

        Match match = matchProposalRepository.findWithLinesById(matchId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy đề xuất đối chiếu (Match): " + matchId
                ));

        IfMatchContext.verifyVersion(match.getVersion());

        if (!match.getStatus().canTransitionTo(MatchStatus.CANCELLED)) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    String.format(
                            "Không thể hủy đề xuất đối chiếu %s đang ở trạng thái %s",
                            matchId, match.getStatus()
                    )
            );
        }

        AuditContextHolder.setManualBeforeSnapshot(buildAuditSnapshot(match));

        UUID actorId = requireCurrentUserId();
        String reason = (request != null && request.reason() != null && !request.reason().isBlank())
                ? request.reason().trim()
                : DEFAULT_CANCEL_REASON;

        // Giải phóng hạn mức đã giữ qua BE-3 theo thứ tự po_line_id tăng dần (chống deadlock)
        if (match.getAllocationState() == AllocationState.RESERVED) {
            List<MatchLine> reservedLines = match.getLines().stream()
                    .filter(line -> line.getAllocationState() == AllocationState.RESERVED)
                    .sorted(Comparator.comparing(MatchLine::getPoLineId))
                    .toList();

            for (MatchLine line : reservedLines) {
                capacityAllocationService.release(line.getPoLineId(), line.getMatchedQty(), line.getMatchedAmount());
            }
            match.markReleased();
            matchProposalRepository.saveAndFlush(match);
        }

        // Đồng bộ hủy Match -> CANCELLED và trả hóa đơn về RECEIVED trong cùng transaction
        MatchProposal cancelled = matchLifecycleApi.markCancelled(matchId, actorId, reason);
        return MatchProposalResponse.from(cancelled);
    }

    private void validateInvoiceEligibility(Invoice invoice) {
        InvoiceStatus status = invoice.getStatus();
        if (status == InvoiceStatus.POSTED
                || status == InvoiceStatus.REJECTED
                || status == InvoiceStatus.VOID
                || status == InvoiceStatus.APPROVED) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    String.format(
                            "Không thể tạo đối chiếu thủ công cho hóa đơn %s đang ở trạng thái %s",
                            invoice.getId(), status
                    )
            );
        }

        boolean hasActiveMatch = matchProposalRepository.existsByInvoiceIdAndStatusIn(
                invoice.getId(),
                List.of(MatchStatus.PROPOSED, MatchStatus.APPROVED)
        );
        if (hasActiveMatch) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Hóa đơn " + invoice.getId() + " đã có một đề xuất đối chiếu đang hoạt động (PROPOSED/APPROVED)"
            );
        }
    }

    private Map<UUID, GoodsReceiptLine> loadReferencedGrnLines(
            List<ManualAllocationLineRequest> allocations,
            Map<UUID, PurchaseOrderLine> poLinesById
    ) {
        Set<UUID> poIdsWithGrn = allocations.stream()
                .filter(a -> a.grnLineId() != null)
                .map(a -> poLinesById.get(a.poLineId()))
                .filter(Objects::nonNull)
                .map(poLine -> poLine.getPurchaseOrder().getId())
                .collect(Collectors.toSet());

        if (poIdsWithGrn.isEmpty()) {
            return Map.of();
        }

        Map<UUID, GoodsReceiptLine> result = new HashMap<>();
        for (UUID poId : poIdsWithGrn) {
            List<GoodsReceipt> grns = goodsReceiptRepository.findAllByPurchaseOrderId(poId);
            for (GoodsReceipt grn : grns) {
                for (GoodsReceiptLine line : grn.getLines()) {
                    result.put(line.getId(), line);
                }
            }
        }
        return result;
    }

    private static Map<String, Object> buildAuditSnapshot(Match match) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("id", match.getId());
        snapshot.put("invoiceId", match.getInvoiceId());
        snapshot.put("status", match.getStatus() != null ? match.getStatus().name() : null);
        snapshot.put("source", match.getSource() != null ? match.getSource().name() : null);
        snapshot.put("allocationState", match.getAllocationState() != null ? match.getAllocationState().name() : null);
        snapshot.put("version", match.getVersion());
        snapshot.put("proposedBy", match.getProposedBy());
        snapshot.put("approvedBy", match.getApprovedBy());
        snapshot.put("lineCount", match.getLines().size());
        return snapshot;
    }

    private static UUID requireCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user && user.id() != null) {
            return user.id();
        }
        throw new BusinessException(
                ErrorCode.UNAUTHORIZED,
                "Không tìm thấy thông tin người dùng đang đăng nhập để thực hiện đối chiếu"
        );
    }
}

