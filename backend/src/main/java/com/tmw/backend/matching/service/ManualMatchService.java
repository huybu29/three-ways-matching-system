package com.tmw.backend.matching.service;

import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import java.util.EnumSet;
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

import com.tmw.backend.allocation.api.AllocationLineRequest;
import com.tmw.backend.allocation.api.BatchReservationResult;
import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.allocation.api.LineReservationResult;
import com.tmw.backend.allocation.api.ReleaseResult;
import com.tmw.backend.allocation.api.ReleaseStatus;
import com.tmw.backend.allocation.api.ReservationStatus;
import com.tmw.backend.audit.api.AuditContextHolder;
import com.tmw.backend.audit.api.Audited;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.common.etag.IfMatchContext;
import com.tmw.backend.common.pagination.CursorCodec;
import com.tmw.backend.common.pagination.CursorResponse;
import com.tmw.backend.common.pagination.PageMeta;
import com.tmw.backend.goodsreceipt.api.GoodsReceiptApi;
import com.tmw.backend.goodsreceipt.api.GoodsReceiptLineInfo;
import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.invoice.api.InvoiceApi;
import com.tmw.backend.invoice.api.InvoiceInfo;
import com.tmw.backend.invoice.api.InvoiceLifecycleApi;
import com.tmw.backend.invoice.api.InvoiceLineAllocationRequest;
import com.tmw.backend.invoice.api.InvoiceLineInfo;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.masterdata.api.TaxCheckApi;
import com.tmw.backend.masterdata.api.ToleranceEvaluation;
import com.tmw.backend.masterdata.api.ToleranceEvaluationApi;
import com.tmw.backend.masterdata.api.TolerancePolicyApi;
import com.tmw.backend.masterdata.api.TolerancePolicyInfo;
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
import com.tmw.backend.matching.variance.ToleranceExceptionEvaluator;
import com.tmw.backend.matching.variance.ToleranceExceptionEvaluator.LinePolicyCheckInput;
import com.tmw.backend.matching.variance.VarianceCalculator;
import com.tmw.backend.matching.variance.VarianceResult;
import com.tmw.backend.purchaseorder.api.PurchaseOrderApi;
import com.tmw.backend.purchaseorder.api.PurchaseOrderLineInfo;

import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ManualMatchService {

    private static final Sort LIST_ORDER = Sort.by(Sort.Direction.ASC, "createdAt", "id");
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final BigDecimal AMOUNT_ROUNDING_TOLERANCE = new BigDecimal("0.0100");
    private static final String DEFAULT_CANCEL_REASON = "Hủy đề xuất đối chiếu theo yêu cầu người dùng";

    private final MatchProposalRepository matchProposalRepository;
    private final ManualMatchQueryRepository manualMatchQueryRepository;
    private final InvoiceApi invoiceApi;
    private final InvoiceLifecycleApi invoiceLifecycleApi;
    private final PurchaseOrderApi purchaseOrderApi;
    private final GoodsReceiptApi goodsReceiptApi;
    private final CapacityAllocationService capacityAllocationService;
    private final MatchLifecycleApi matchLifecycleApi;
    private final VarianceCalculator varianceCalculator;
    private final ToleranceEvaluationApi toleranceEvaluationApi;
    private final TolerancePolicyApi tolerancePolicyApi;
    private final ToleranceExceptionEvaluator toleranceExceptionEvaluator;
    private final TaxCheckApi taxCheckApi;
    private final ExceptionFactoryService exceptionFactoryService;

    private static final Set<ExceptionType> CLOSABLE_TYPES = EnumSet.of(
            ExceptionType.MISSING_PO,
            ExceptionType.NO_CANDIDATE_PO,
            ExceptionType.MISSING_GRN,
            ExceptionType.CAPACITY_EXCEEDED,
            ExceptionType.CURRENCY_MISMATCH,
            ExceptionType.QTY_VARIANCE,
            ExceptionType.PRICE_VARIANCE,
            ExceptionType.AMOUNT_VARIANCE
    );

    private record EvaluatedMatchLine(
            UUID invoiceLineId,
            UUID poId,
            UUID poLineId,
            BigDecimal invoiceQty,
            BigDecimal referenceQty,
            BigDecimal invoiceUnitPrice,
            BigDecimal poUnitPrice,
            BigDecimal grnQty,
            boolean grnPresent,
            VarianceResult variance,
            ToleranceEvaluation evaluation
    ) {
    }

    @Transactional(rollbackFor = Exception.class)
    @Audited(action = "CREATE", entityType = "MATCH", entityId = "#result.id()")
    public MatchProposalResponse createManualMatch(ManualMatchRequest request) {
        if (request == null || request.invoiceId() == null || request.allocations() == null || request.allocations().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Dữ liệu tạo đối chiếu thủ công không hợp lệ");
        }

        UUID actorId = requireCurrentUserId();

     var lockedInvoice = invoiceLifecycleApi.lockForMatching(request.invoiceId());
     InvoiceInfo invoice = invoiceApi.findById(lockedInvoice.invoiceId())
             .orElseThrow(() -> new BusinessException(
                     ErrorCode.NOT_FOUND,
                     "Không tìm thấy hóa đơn: " + request.invoiceId()
             ));

     validateInvoiceEligibility(invoice);

        Map<UUID, InvoiceLineInfo> invoiceLinesById = invoiceApi.findLinesByInvoiceId(invoice.id()).stream()
                .collect(Collectors.toMap(InvoiceLineInfo::id, Function.identity()));

        Set<UUID> poLineIds = new HashSet<>();
        Set<String> seenPairs = new HashSet<>();
        Map<UUID, BigDecimal> requestedQtyPerInvoiceLine = new HashMap<>();

        for (ManualAllocationLineRequest alloc : request.allocations()) {
            InvoiceLineInfo invLine = invoiceLinesById.get(alloc.invoiceLineId());
            if (invLine == null) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR,
                        "Dòng hóa đơn (invoice_line_id=" + alloc.invoiceLineId() + ") không thuộc hóa đơn " + invoice.id()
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
            InvoiceLineInfo invLine = invoiceLinesById.get(entry.getKey());
            BigDecimal remainingOnInvLine = invLine.unmatchedQty();
            if (entry.getValue().compareTo(remainingOnInvLine) > 0) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR,
                        String.format(
                                "Tổng số lượng ghép (%s) vượt quá số lượng chưa đối chiếu (%s) của dòng hóa đơn %s",
                                entry.getValue().toPlainString(),
                                remainingOnInvLine.toPlainString(),
                                invLine.id()
                        )
                );
            }
        }

        Map<UUID, PurchaseOrderLineInfo> poLinesById = purchaseOrderApi.findLinesByIds(poLineIds).stream()
                .collect(Collectors.toMap(PurchaseOrderLineInfo::id, Function.identity()));

        for (UUID poLineId : poLineIds) {
            if (!poLinesById.containsKey(poLineId)) {
                throw new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy dòng đơn đặt hàng (po_line_id): " + poLineId
                );
            }
        }

        Map<UUID, GoodsReceiptLineInfo> grnLinesById = loadReferencedGrnLines(request.allocations(), poLinesById);

        boolean defaultRequireGrn = Boolean.TRUE.equals(request.requireGrn());
        List<AllocationLineRequest> batchReserveItems = new ArrayList<>(request.allocations().size());
        List<EvaluatedMatchLine> evaluatedLines = new ArrayList<>(request.allocations().size());
        List<TaxCheckApi.LineVat> lineVats = new ArrayList<>(request.allocations().size());

        Match match = new Match(
                invoice.id(),
                MatchSource.MANUAL,
                null,
                BigDecimal.ONE,
                actorId
        );

        for (ManualAllocationLineRequest alloc : request.allocations()) {
            InvoiceLineInfo invLine = invoiceLinesById.get(alloc.invoiceLineId());
            PurchaseOrderLineInfo poLine = poLinesById.get(alloc.poLineId());
            CurrencyCode poCurrency = CurrencyCode.valueOf(poLine.currencyCode());

            GoodsReceiptLineInfo grnLine = null;
            if (alloc.grnLineId() != null) {
                grnLine = grnLinesById.get(alloc.grnLineId());
                if (grnLine == null) {
                    throw new BusinessException(
                            ErrorCode.NOT_FOUND,
                            "Không tìm thấy dòng phiếu nhập kho (grn_line_id): " + alloc.grnLineId()
                    );
                }
                if (!poLine.id().equals(grnLine.poLineId())) {
                    throw new BusinessException(
                            ErrorCode.VALIDATION_ERROR,
                            String.format("Dòng GRN %s không thuộc dòng PO %s", alloc.grnLineId(), poLine.id())
                    );
                }
            }

            BigDecimal normQty = alloc.qty().setScale(4, RoundingMode.HALF_UP);
            MatchType matchType = alloc.grnLineId() != null ? MatchType.THREE_WAY : MatchType.TWO_WAY;

            MatchLine matchLine = new MatchLine(
                    invLine.id(),
                    poLine.purchaseOrderId(),
                    poLine.id(),
                    alloc.grnLineId(),
                    matchType,
                    normQty,
                    invLine.unitPrice(),
                    poLine.unitPrice()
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
                                    invLine.id()
                            )
                    );
                }
            }

            boolean grnPresent = grnLine != null;
            BigDecimal grnQty = grnPresent ? grnLine.receivedQty() : ZERO;
            // Ghép ít hơn số đã nhận/đã đặt là giao hoặc xuất hóa đơn từng phần, không phải lệch số lượng
            BigDecimal referenceQty = (grnPresent ? grnLine.receivedQty() : poLine.orderedQty()).min(normQty);

            VarianceResult variance = varianceCalculator.calculate(
                    normQty,
                    referenceQty,
                    invLine.unitPrice(),
                    poLine.unitPrice(),
                    invoice.currency(),
                    poCurrency
            );

            BigDecimal documentAmount = invoice.total() != null ? invoice.total() : matchLine.getMatchedAmount();
            ToleranceEvaluation evaluation = toleranceEvaluationApi.evaluate(
                    invoice.supplierId(),
                    poLine.itemCategory(),
                    documentAmount,
                    variance.qtyVariancePct(),
                    variance.priceVariancePct(),
                    variance.amountVariance(),
                    grnPresent
            );

            if (match.getTolerancePolicyId() == null && evaluation.policyId() != null) {
                match.assignTolerancePolicy(evaluation.policyId());
            }

            matchLine.applyVariance(variance, evaluation.withinTolerance());
            matchLine.assignConfidenceScore(BigDecimal.ONE);
            match.addLine(matchLine);

            evaluatedLines.add(new EvaluatedMatchLine(
                    invLine.id(),
                    poLine.purchaseOrderId(),
                    poLine.id(),
                    normQty,
                    referenceQty,
                    invLine.unitPrice(),
                    poLine.unitPrice(),
                    grnQty,
                    grnPresent,
                    variance,
                    evaluation
            ));

            lineVats.add(new TaxCheckApi.LineVat(
                    invLine.id(),
                    poLine.id(),
                    invLine.vatRate(),
                    poLine.vatRate()
            ));

            boolean lineRequireGrn = defaultRequireGrn || alloc.grnLineId() != null;
            batchReserveItems.add(new AllocationLineRequest(
                    poLine.id(),
                    matchLine.getMatchedQty(),
                    poLineAmount(matchLine.getMatchedQty(), poLine.unitPrice()),
                    lineRequireGrn
            ));
        }

       
       List<AllocationLineRequest> orderedReserveItems = batchReserveItems.stream()
                .sorted(Comparator.comparing(item -> item.poLineId().toString()))
                .toList();
        BatchReservationResult batchResult = capacityAllocationService.reserveBatch(orderedReserveItems);
        if (!batchResult.allSucceeded()) {
            LineReservationResult firstFailure = batchResult.failures().get(0);
            if (firstFailure.status() == ReservationStatus.NOT_FOUND) {
                throw new BusinessException(ErrorCode.NOT_FOUND, firstFailure.reason());
            }
            throw BusinessException.capacityExceeded(firstFailure.reason(), firstFailure.currentCapacity());
        }

        match.markReserved();

        List<InvoiceLineAllocationRequest> invoiceLineAllocations = requestedQtyPerInvoiceLine.entrySet().stream()
                .sorted(Comparator.comparing(entry -> entry.getKey().toString()))
                .map(entry -> new InvoiceLineAllocationRequest(entry.getKey(), entry.getValue()))
                .toList();
        invoiceLifecycleApi.reserveMatchedQuantities(invoice.id(), invoiceLineAllocations);

        Match saved = matchProposalRepository.saveAndFlush(match);

        List<MatchExceptionDto> openBefore = exceptionFactoryService.findOpenByInvoiceId(invoice.id());
        Set<UUID> currentExceptionIds = new HashSet<>();
        recordToleranceExceptions(invoice.id(), saved.getId(), evaluatedLines)
                .forEach(ex -> currentExceptionIds.add(ex.id()));
        recordTaxExceptions(invoice, saved.getId(), request.supplierTaxCode(), lineVats)
                .forEach(ex -> currentExceptionIds.add(ex.id()));
        closeObsoleteExceptions(
                openBefore, currentExceptionIds, invoiceLinesById, requestedQtyPerInvoiceLine, actorId
        );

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

        if (match.getAllocationState() == AllocationState.RESERVED) {
            List<MatchLine> reservedLines = match.getLines().stream()
                    .filter(line -> line.getAllocationState() == AllocationState.RESERVED)
                    .sorted(Comparator.comparing((MatchLine line) -> line.getPoLineId().toString())
                            .thenComparing(MatchLine::getId, Comparator.nullsLast(Comparator.comparing(UUID::toString))))
                    .toList();

            for (MatchLine line : reservedLines) {
                ReleaseResult releaseResult = capacityAllocationService.releaseForMatchLine(line.getId());
                if (releaseResult.status() == ReleaseStatus.NOT_FOUND) {
                    throw new BusinessException(
                            ErrorCode.NOT_FOUND,
                            "Không tìm thấy dòng phân bổ đối chiếu (match_line): " + line.getId()
                    );
                }
                if (releaseResult.status() == ReleaseStatus.SKIPPED_NOT_RESERVED
                        && "ALLOCATED".equals(releaseResult.previousAllocationState())) {
                    throw new BusinessException(
                            ErrorCode.INVALID_STATE_TRANSITION,
                            "Không thể hủy dòng đối chiếu đã hạch toán (ALLOCATED): " + line.getId()
                    );
                }
            }
            match.markReleased();
            matchProposalRepository.saveAndFlush(match);
        }

        MatchProposal cancelled = matchLifecycleApi.markCancelled(matchId, actorId, reason);
        return MatchProposalResponse.from(cancelled);
    }

    /**
     * Ngoại lệ còn mở từ lần đối chiếu trước (thiếu PO, thiếu GRN, vượt hạn mức...) được đóng khi
     * dòng hóa đơn liên quan đã ghép đủ; ngoại lệ cấp hóa đơn chỉ đóng khi mọi dòng đã ghép đủ.
     */
    private void closeObsoleteExceptions(
            List<MatchExceptionDto> openBefore,
            Set<UUID> currentExceptionIds,
            Map<UUID, InvoiceLineInfo> invoiceLinesById,
            Map<UUID, BigDecimal> requestedQtyPerInvoiceLine,
            UUID actorId
    ) {
        Set<UUID> fullyMatchedLineIds = invoiceLinesById.values().stream()
                .filter(line -> requestedQtyPerInvoiceLine.getOrDefault(line.id(), ZERO)
                        .compareTo(line.unmatchedQty()) >= 0)
                .map(InvoiceLineInfo::id)
                .collect(Collectors.toSet());
        boolean invoiceFullyMatched = fullyMatchedLineIds.size() == invoiceLinesById.size();

        List<UUID> obsoleteIds = openBefore.stream()
                .filter(ex -> !currentExceptionIds.contains(ex.id()))
                .filter(ex -> CLOSABLE_TYPES.contains(ex.exceptionType()))
                .filter(ex -> ex.invoiceLineId() == null
                        ? invoiceFullyMatched
                        : fullyMatchedLineIds.contains(ex.invoiceLineId()))
                .map(MatchExceptionDto::id)
                .toList();
        if (!obsoleteIds.isEmpty()) {
            exceptionFactoryService.waiveOpenExceptions(
                    obsoleteIds, actorId, "Tự động đóng sau khi ghép thủ công đủ số lượng"
            );
        }
    }

    private List<MatchExceptionDto> recordToleranceExceptions(
            UUID invoiceId,
            UUID matchId,
            List<EvaluatedMatchLine> evaluatedLines
    ) {
        List<MatchExceptionDto> recorded = new ArrayList<>();
        Map<UUID, TolerancePolicyInfo> policyCache = new HashMap<>();
        for (EvaluatedMatchLine ev : evaluatedLines) {
            if (ev.evaluation().withinTolerance()) {
                continue;
            }
            TolerancePolicyInfo policyInfo = ev.evaluation().policyId() == null
                    ? null
                    : policyCache.computeIfAbsent(
                            ev.evaluation().policyId(),
                            id -> tolerancePolicyApi.findInfoById(id).orElse(null)
                    );
            recorded.addAll(toleranceExceptionEvaluator.recordFromEvaluation(
                    new LinePolicyCheckInput(
                            invoiceId,
                            ev.invoiceLineId(),
                            ev.poId(),
                            ev.poLineId(),
                            matchId,
                            ev.invoiceQty(),
                            ev.referenceQty(),
                            ev.invoiceUnitPrice(),
                            ev.poUnitPrice(),
                            ev.grnQty(),
                            ev.grnQty(),
                            ev.grnPresent()
                    ),
                    ev.variance(),
                    ev.evaluation(),
                    policyInfo,
                    true
            ));
        }
        return recorded;
    }

    private List<MatchExceptionDto> recordTaxExceptions(
            InvoiceInfo invoice,
            UUID matchId,
            String requestTaxCode,
            List<TaxCheckApi.LineVat> lineVats
    ) {
        String effectiveTaxCode = requestTaxCode != null ? requestTaxCode : invoice.supplierTaxCode();
        if (effectiveTaxCode != null) {
            return taxCheckApi.checkAndRecord(
                    invoice.id(), matchId, invoice.supplierId(), effectiveTaxCode, lineVats
            );
        }
        return taxCheckApi.checkVatRatesAndRecord(invoice.id(), matchId, lineVats);
    }

    private void validateInvoiceEligibility(InvoiceInfo invoice) {
        InvoiceStatus status = invoice.status();
        if (status == InvoiceStatus.POSTED
                || status == InvoiceStatus.REJECTED
                || status == InvoiceStatus.VOID
                || status == InvoiceStatus.APPROVED) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    String.format(
                            "Không thể tạo đối chiếu thủ công cho hóa đơn %s đang ở trạng thái %s",
                            invoice.id(), status
                    )
            );
        }

        boolean hasActiveMatch = matchProposalRepository.existsByInvoiceIdAndStatusIn(
                invoice.id(),
                List.of(MatchStatus.PROPOSED, MatchStatus.APPROVED)
        );
        if (hasActiveMatch) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Hóa đơn " + invoice.id() + " đã có một đề xuất đối chiếu đang hoạt động (PROPOSED/APPROVED)"
            );
        }
    }

    private Map<UUID, GoodsReceiptLineInfo> loadReferencedGrnLines(
            List<ManualAllocationLineRequest> allocations,
            Map<UUID, PurchaseOrderLineInfo> poLinesById
    ) {
        Set<UUID> poIdsWithGrn = allocations.stream()
                .filter(a -> a.grnLineId() != null)
                .map(a -> poLinesById.get(a.poLineId()))
                .filter(Objects::nonNull)
                .map(PurchaseOrderLineInfo::purchaseOrderId)
                .collect(Collectors.toSet());

        if (poIdsWithGrn.isEmpty()) {
            return Map.of();
        }

        return goodsReceiptApi.findLinesByPurchaseOrderIds(poIdsWithGrn).stream()
                .collect(Collectors.toMap(GoodsReceiptLineInfo::id, Function.identity()));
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
   private static BigDecimal poLineAmount(BigDecimal qty, BigDecimal poUnitPrice) {
        return qty.multiply(poUnitPrice).setScale(4, RoundingMode.HALF_UP);
    }
}