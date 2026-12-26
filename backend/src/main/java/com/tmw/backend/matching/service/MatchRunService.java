package com.tmw.backend.matching.service;

import java.util.Collections;
import com.tmw.backend.matching.dto.MatchRunRequest;
import com.tmw.backend.matching.strategy.AutoMatchingStrategy.LineIssueType;
import com.tmw.backend.purchaseorder.api.PoLineCandidateInfo;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.audit.api.AuditContextHolder;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.allocation.api.AllocationLineRequest;
import com.tmw.backend.allocation.api.BatchReservationResult;
import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.allocation.api.CapacitySnapshot;
import com.tmw.backend.allocation.api.LineReservationResult;
import com.tmw.backend.allocation.api.ReservationStatus;
import com.tmw.backend.audit.api.AuditLogPublisher;
import com.tmw.backend.audit.api.AuditSnapshotProvider;
import com.tmw.backend.audit.api.Audited;
import static com.tmw.backend.common.decimal.DecimalScales.MONEY_SCALE;
import static com.tmw.backend.common.decimal.DecimalScales.QTY_SCALE;
import static com.tmw.backend.common.decimal.DecimalScales.ROUNDING;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceApi;
import com.tmw.backend.invoice.api.InvoiceInfo;
import com.tmw.backend.invoice.api.InvoiceLifecycleApi;
import com.tmw.backend.invoice.api.InvoiceLifecycleSnapshot;
import com.tmw.backend.invoice.api.InvoiceLineAllocationRequest;
import com.tmw.backend.invoice.api.InvoiceLineInfo;
import com.tmw.backend.masterdata.api.TaxCheckApi;
import com.tmw.backend.masterdata.api.ToleranceEvaluation;
import com.tmw.backend.masterdata.api.ToleranceEvaluationApi;
import com.tmw.backend.matchexception.api.CreateMatchExceptionCommand;
import com.tmw.backend.matchexception.api.ExceptionDetailsStandard;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matching.api.MatchSource;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.matching.candidate.CandidateFinder;
import com.tmw.backend.matching.candidate.CandidateSearchCriteria;
import com.tmw.backend.matching.candidate.PoLineCandidateResult;
import com.tmw.backend.matching.dto.MatchRunResponse;
import com.tmw.backend.matching.entity.Match;
import com.tmw.backend.matching.entity.MatchLine;
import com.tmw.backend.matching.repository.MatchProposalRepository;
import com.tmw.backend.matching.scoring.ConfidenceBreakdown;
import com.tmw.backend.matching.scoring.ConfidenceScorer;
import com.tmw.backend.matching.strategy.AutoMatchingStrategy;
import com.tmw.backend.matching.strategy.AutoMatchingStrategy.AllocationPlan;
import com.tmw.backend.matching.strategy.AutoMatchingStrategy.LineCandidateBundle;
import com.tmw.backend.matching.strategy.AutoMatchingStrategy.LineIssue;
import com.tmw.backend.matching.strategy.AutoMatchingStrategy.PlannedPair;
import com.tmw.backend.matching.variance.ToleranceExceptionEvaluator;
import com.tmw.backend.matching.variance.ToleranceExceptionEvaluator.LinePolicyCheckInput;
import com.tmw.backend.matching.variance.VarianceCalculator;
import com.tmw.backend.matching.variance.VarianceResult;
import com.tmw.backend.purchaseorder.api.PurchaseOrderApi;
import com.tmw.backend.purchaseorder.api.PurchaseOrderInfo;
import com.tmw.backend.purchaseorder.api.PurchaseOrderLineInfo;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MatchRunService {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(QTY_SCALE, ROUNDING);
    private static final List<MatchStatus> ACTIVE_MATCH_STATUSES =
            List.of(MatchStatus.PROPOSED, MatchStatus.APPROVED);
    private static final int MAX_CANDIDATES_PER_LINE = 50;
    private static final int MAX_SUMMARY_REASON_LEN = 500;

    private final InvoiceApi invoiceApi;
    private final InvoiceLifecycleApi invoiceLifecycleApi;
    private final PurchaseOrderApi purchaseOrderApi;
    private final TaxCheckApi taxCheckApi;
    private final MatchProposalRepository matchProposalRepository;
    private final CandidateFinder candidateFinder;
    private final AutoMatchingStrategy autoMatchingStrategy;
    private final CapacityAllocationService capacityAllocationService;
    private final VarianceCalculator varianceCalculator;
    private final ToleranceEvaluationApi toleranceEvaluationApi;
    private final ToleranceExceptionEvaluator toleranceExceptionEvaluator;
    private final ExceptionFactoryService exceptionFactoryService;
    private final MatchingExceptionEvaluator matchingExceptionEvaluator;
    private final ConfidenceScorer confidenceScorer;
    private final AuditLogPublisher auditLogPublisher;
    private final AuditSnapshotProvider auditSnapshotProvider;

    private record EvaluatedReservedPair(
            PlannedPair pair,
            VarianceResult variance,
            ToleranceEvaluation evaluation
    ) {
    }

    @Transactional
    @Audited(action = "AUTO_MATCH", entityType = "INVOICE", entityId = "#invoiceId")
    public MatchRunResponse runAutoMatch(UUID invoiceId, UUID triggeredBy) {
        return execute(invoiceId, triggeredBy, MatchRunRequest.AUTOMATIC);
    }

    @Transactional
    @Audited(action = "AUTO_MATCH", entityType = "INVOICE", entityId = "#invoiceId")
    public MatchRunResponse runAutoMatch(UUID invoiceId, UUID triggeredBy, MatchRunRequest request) {
        return execute(invoiceId, triggeredBy, request);
    }

    private MatchRunResponse execute(UUID invoiceId, UUID triggeredBy, MatchRunRequest request) {
        if (invoiceId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "invoiceId không được để trống");
        }
        if (triggeredBy == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "triggeredBy không được để trống");
        }

        InvoiceStatus statusBefore = invoiceApi.findById(invoiceId).map(InvoiceInfo::status).orElse(null);

        // 1. Khóa hóa đơn FOR UPDATE NOWAIT (lần 2 đồng thời -> 409 LOCK_CONFLICT) và chuyển RECEIVED/EXCEPTION -> MATCHING
        invoiceLifecycleApi.startMatching(invoiceId);
        if (statusBefore != null) {
            AuditContextHolder.setManualBeforeSnapshot(Map.of(
                    "invoiceId", invoiceId.toString(),
                    "invoiceStatus", statusBefore.name()
            ));
        }

        if (matchProposalRepository.existsByInvoiceIdAndStatusIn(invoiceId, ACTIVE_MATCH_STATUSES)) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Hóa đơn " + invoiceId + " đã có bản ghi đối chiếu đang hiệu lực (PROPOSED/APPROVED)"
            );
        }

        InvoiceInfo invoice = invoiceApi.findById(invoiceId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy hóa đơn: " + invoiceId
                ));

        List<InvoiceLineInfo> pendingLines = invoiceApi.findLinesByInvoiceId(invoiceId).stream()
                .filter(l -> l.unmatchedQty() != null && l.unmatchedQty().signum() > 0)
                .sorted(Comparator.comparing(InvoiceLineInfo::lineNo))
                .toList();

        if (pendingLines.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Hóa đơn " + invoiceId + " không còn dòng nào cần đối chiếu (unmatched_qty > 0)"
            );
        }

        // 1b. Chặn sớm DUPLICATE_INVOICE đang OPEN: không giữ chỗ hạn mức PO và tuyệt đối không auto-waive
        List<MatchExceptionDto> existingOpen = exceptionFactoryService.findOpenByInvoiceId(invoiceId);
        List<MatchExceptionDto> duplicateOpen = existingOpen.stream()
                .filter(ex -> ex.exceptionType() == ExceptionType.DUPLICATE_INVOICE)
                .toList();
        if (!duplicateOpen.isEmpty()) {
            return completeWithBlockingExceptions(invoiceId, pendingLines.size(), duplicateOpen);
        }

        // 1c. Chặn sớm TAX_CODE_MISMATCH (Phương án 1): sai MST thì không giữ chỗ hạn mức PO
        Set<ExceptionType> closableTypes = new LinkedHashSet<>(
                MatchingExceptionEvaluator.DEFAULT_AUTO_MATCH_CLOSABLE_TYPES
        );
        if (invoice.supplierTaxCode() != null) {
            List<MatchExceptionDto> taxCodeExceptions = taxCheckApi.checkAndRecord(
                    invoiceId,
                    null,
                    invoice.supplierId(),
                    invoice.supplierTaxCode(),
                    List.of()
            );
            closableTypes.add(ExceptionType.TAX_CODE_MISMATCH);
            if (!taxCodeExceptions.isEmpty()) {
                return completeWithBlockingExceptions(invoiceId, pendingLines.size(), taxCodeExceptions);
            }
        }

        // 2. Chính sách mặc định của hóa đơn (chưa xét nhóm hàng); luôn chọn theo tổng giá trị hóa đơn
        BigDecimal docAmount = invoice.total() != null
                ? invoice.total()
                : pendingLines.stream()
                        .map(l -> l.unmatchedQty().multiply(l.unitPrice()))
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
                        .setScale(MONEY_SCALE, ROUNDING);

        ToleranceEvaluation policyProbe = toleranceEvaluationApi.evaluateWithPolicy(
                request.policyId(),
                invoice.supplierId(),
                null,
                docAmount,
                ZERO,
                ZERO,
                ZERO,
                false
        );
        // 3. Tìm ứng viên (luôn truyền requireGrn = false để phân biệt MISSING_PO và MISSING_GRN)
        // Người dùng đã chỉ định PO thì lựa chọn đó thay cho PO và dòng PO ghi trên hóa đơn
        boolean poChosenByUser = !request.candidatePoIds().isEmpty();
        for (UUID poId : request.candidatePoIds()) {
            if (!purchaseOrderApi.existsById(poId)) {
                throw new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND, "Không tìm thấy đơn đặt hàng trong candidate_po_ids: " + poId
                );
            }
        }
        UUID invoicePoIdHint = poChosenByUser ? null : invoiceApi.findPurchaseOrderId(invoiceId).orElse(null);
        Map<UUID, UUID> poLineHints = poChosenByUser ? Map.of() : invoiceApi.findPoLineHintsByInvoiceId(invoiceId);
        List<UUID> poIdsToSearch = poChosenByUser
                ? request.candidatePoIds()
                : Collections.singletonList(invoicePoIdHint);

        List<LineCandidateBundle> bundles = new ArrayList<>(pendingLines.size());
        Map<UUID, Boolean> requireGrnByLineId = new LinkedHashMap<>();
        Map<UUID, PoLineCandidateInfo> exhaustedByLineId = new LinkedHashMap<>();
        for (InvoiceLineInfo line : pendingLines) {
            List<PoLineCandidateResult> candidates = new ArrayList<>();
            for (UUID poId : poIdsToSearch) {
                candidates.addAll(candidateFinder.findCandidates(new CandidateSearchCriteria(
                        poId,
                        null,
                        poLineHints.get(line.id()),
                        invoice.supplierId(),
                        line.itemCode(),
                        null,
                        null,
                        line.unitPrice(),
                        line.unmatchedQty(),
                        null,
                        null,
                        false,
                        MAX_CANDIDATES_PER_LINE
                )));
            }
            bundles.add(new LineCandidateBundle(line, candidates));

            // Yêu cầu GRN theo chính sách của nhóm hàng trên dòng PO phù hợp nhất
            ToleranceEvaluation linePolicy = candidates.isEmpty() || candidates.get(0).itemCategory() == null
                    ? policyProbe
                    : toleranceEvaluationApi.evaluateWithPolicy(
                            request.policyId(), invoice.supplierId(), candidates.get(0).itemCategory(), docAmount,
                            ZERO, ZERO, ZERO, false
                    );
            requireGrnByLineId.put(line.id(), !linePolicy.grnRequirementMet());

            if (candidates.isEmpty()) {
                for (UUID poId : poIdsToSearch) {
                    purchaseOrderApi.findExhaustedCandidate(
                            poId, poLineHints.get(line.id()), invoice.supplierId(), line.itemCode()
                    ).ifPresent(exhausted -> exhaustedByLineId.putIfAbsent(line.id(), exhausted));
                }
            }
        }

        // 4. Phân bổ (1-n, n-1, giao hàng nhiều đợt / nhiều GRN từng phần)
        AllocationPlan plan = autoMatchingStrategy.planAllocations(
                bundles, line -> requireGrnByLineId.getOrDefault(line.id(), true)
        );

        // 5a. Kiểm tra tiền tệ PO trước khi giữ chỗ hạn mức (tránh hóa đơn USD giữ chỗ trên PO VND)
        Set<UUID> candidatePoIds = new LinkedHashSet<>();
        for (PlannedPair pair : plan.pairs()) {
            candidatePoIds.add(pair.candidate().poId());
        }
        if (invoicePoIdHint != null) {
            candidatePoIds.add(invoicePoIdHint);
        }

        Map<UUID, CurrencyCode> poCurrencyByPoId = new LinkedHashMap<>();
        for (UUID poId : candidatePoIds) {
            purchaseOrderApi.findById(poId)
                    .map(MatchRunService::resolvePoCurrency)
                    .ifPresent(currency -> poCurrencyByPoId.put(poId, currency));
        }

        List<PlannedPair> reservedPairs = new ArrayList<>();
        List<CreateMatchExceptionCommand> nonVarianceCommands = new ArrayList<>();

        for (LineIssue issue : plan.issues()) {
            PoLineCandidateInfo exhausted = issue.type() == LineIssueType.MISSING_PO
                    ? exhaustedByLineId.get(issue.invoiceLine().id())
                    : null;
            nonVarianceCommands.add(exhausted != null
                    ? buildExhaustedPoCommand(invoiceId, issue, exhausted)
                    : toExceptionCommand(invoice, issue));
        }

        boolean currencyChecked = false;
        boolean hasCurrencyMismatch = false;
        List<PlannedPair> eligiblePairs = new ArrayList<>(plan.pairs().size());
        for (PlannedPair pair : plan.pairs()) {
            CurrencyCode poCurrency = poCurrencyByPoId.get(pair.candidate().poId());
            if (invoice.currency() != null && poCurrency != null) {
                currencyChecked = true;
                if (invoice.currency() != poCurrency) {
                    hasCurrencyMismatch = true;
                    nonVarianceCommands.add(buildCurrencyMismatchCommand(
                            invoiceId, pair.candidate().poNumber(), poCurrency, invoice.currency()
                    ));
                    continue;
                }
            }
            eligiblePairs.add(pair);
        }
        if (!hasCurrencyMismatch && plan.pairs().isEmpty() && invoicePoIdHint != null) {
            CurrencyCode hintPoCurrency = poCurrencyByPoId.get(invoicePoIdHint);
            if (invoice.currency() != null && hintPoCurrency != null) {
                currencyChecked = true;
                if (invoice.currency() != hintPoCurrency) {
                    hasCurrencyMismatch = true;
                    nonVarianceCommands.add(buildCurrencyMismatchCommand(
                            invoiceId, null, hintPoCurrency, invoice.currency()
                    ));
                }
            }
        }
        if (currencyChecked && !hasCurrencyMismatch) {
            closableTypes.add(ExceptionType.CURRENCY_MISMATCH);
        }

        // 5b. Giữ chỗ hàng loạt qua BE-3 chỉ cho các cặp hợp lệ tiền tệ
        if (!eligiblePairs.isEmpty()) {
            List<AllocationLineRequest> allocationRequests = eligiblePairs.stream()
                    .map(p -> new AllocationLineRequest(
                            p.candidate().poLineId(),
                            p.matchedQty(),
                            p.poLineAmount(),
                            requireGrnByLineId.getOrDefault(p.invoiceLine().id(), true)
                    ))
                    .toList();

            BatchReservationResult batchResult = capacityAllocationService.reserveBatch(allocationRequests);
            List<LineReservationResult> results = batchResult.results();

            for (int i = 0; i < eligiblePairs.size(); i++) {
                PlannedPair pair = eligiblePairs.get(i);
                LineReservationResult res = results.get(i);

                if (res.reserved()) {
                    reservedPairs.add(pair);
                } else {
                    nonVarianceCommands.add(buildReservationFailureCommand(invoice.id(), pair, res));
                }
            }
        }

        // 6. Tính variance, đánh giá dung sai, tạo Match (source = AUTO), cập nhật matched_qty & kiểm tra VAT
        List<MatchExceptionDto> allExceptions = new ArrayList<>();
        Match savedMatch = null;
        BigDecimal overallConfidence = ZERO;
        UUID resolvedPolicyId = policyProbe.policyId();

        if (!reservedPairs.isEmpty()) {
            List<EvaluatedReservedPair> evaluated = new ArrayList<>(reservedPairs.size());
            List<ConfidenceBreakdown> breakdowns = new ArrayList<>(reservedPairs.size());

            for (PlannedPair pair : reservedPairs) {
                CurrencyCode poCurrency = poCurrencyByPoId.get(pair.candidate().poId());
                VarianceResult variance = varianceCalculator.calculate(
                        pair.matchedQty(),
                        pair.matchedQty(),
                        pair.invoiceLine().unitPrice(),
                        pair.candidate().unitPrice(),
                        invoice.currency(),
                        poCurrency
                );

                boolean grnPresent = pair.grnLineId() != null;
                ToleranceEvaluation eval = toleranceEvaluationApi.evaluateWithPolicy(
                        request.policyId(),
                        invoice.supplierId(),
                        pair.candidate().itemCategory(),
                        docAmount,
                        variance.qtyVariancePct(),
                        variance.priceVariancePct(),
                        variance.amountVariance(),
                        grnPresent
                );
                if (eval.policyId() != null) {
                    resolvedPolicyId = eval.policyId();
                }

                evaluated.add(new EvaluatedReservedPair(pair, variance, eval));
                breakdowns.add(pair.candidate().confidence());
            }

            overallConfidence = confidenceScorer.aggregateOverall(breakdowns);
            Match match = new Match(
                    invoiceId,
                    MatchSource.AUTO,
                    resolvedPolicyId,
                    overallConfidence,
                    triggeredBy
            );

            Map<UUID, BigDecimal> reservedByInvoiceLine = new LinkedHashMap<>();
            for (EvaluatedReservedPair ep : evaluated) {
                PlannedPair pair = ep.pair();
                MatchLine matchLine = new MatchLine(
                        pair.invoiceLine().id(),
                        pair.candidate().poId(),
                        pair.candidate().poLineId(),
                        pair.grnLineId(),
                        pair.matchType(),
                        pair.matchedQty(),
                        pair.invoiceLine().unitPrice(),
                        pair.candidate().unitPrice()
                );
                matchLine.applyVariance(ep.variance(), ep.evaluation().withinTolerance());
                matchLine.assignConfidenceScore(pair.candidate().confidence().overallScore());
                match.addLine(matchLine);

                reservedByInvoiceLine.merge(pair.invoiceLine().id(), pair.matchedQty(), BigDecimal::add);
            }

            match.markReserved();
            savedMatch = matchProposalRepository.saveAndFlush(match);
            auditLogPublisher.publish(
                    "MATCH",
                    "CREATE",
                    savedMatch.getId(),
                    null,
                    auditSnapshotProvider.toSnapshotMap(savedMatch.toProposal())
            );

            // Đồng bộ matched_qty (BE-4) trong cùng transaction
            List<InvoiceLineAllocationRequest> invoiceAllocations = reservedByInvoiceLine.entrySet().stream()
                    .map(e -> new InvoiceLineAllocationRequest(e.getKey(), e.getValue()))
                    .toList();
            invoiceLifecycleApi.reserveMatchedQuantities(invoiceId, invoiceAllocations);

            // Ghi ngoại lệ chênh lệch dung sai gắn match_id
            for (EvaluatedReservedPair ep : evaluated) {
                if (ep.evaluation().withinTolerance()) {
                    continue;
                }
                PlannedPair pair = ep.pair();
                boolean grnPresent = pair.grnLineId() != null;
                List<MatchExceptionDto> varEx = toleranceExceptionEvaluator.recordFromEvaluation(
                        new LinePolicyCheckInput(
                                invoiceId,
                                pair.invoiceLine().id(),
                                pair.candidate().poId(),
                                pair.candidate().poLineId(),
                                savedMatch.getId(),
                                pair.matchedQty(),
                                pair.matchedQty(),
                                pair.invoiceLine().unitPrice(),
                                pair.candidate().unitPrice(),
                                pair.candidate().totalReceivedGrnQty(),
                                pair.candidate().remainingGrnQty(),
                                grnPresent
                        ),
                        ep.variance(),
                        ep.evaluation(),
                        null,
                        !grnPresent
                );
                allExceptions.addAll(varEx);
            }

            // 6b. Kiểm tra thuế suất VAT từng dòng ghép và gộp vào allExceptions
            Set<UUID> reservedPoLineIds = evaluated.stream()
                    .map(ep -> ep.pair().candidate().poLineId())
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            Map<UUID, PurchaseOrderLineInfo> poLinesById = reservedPoLineIds.isEmpty()
                    ? Map.of()
                    : purchaseOrderApi.findLinesByIds(reservedPoLineIds).stream()
                            .collect(Collectors.toMap(
                                    PurchaseOrderLineInfo::id,
                                    line -> line,
                                    (a, b) -> a
                            ));

            List<TaxCheckApi.LineVat> lineVats = new ArrayList<>(evaluated.size());
            for (EvaluatedReservedPair ep : evaluated) {
                PlannedPair pair = ep.pair();
                PurchaseOrderLineInfo poLineInfo = poLinesById.get(pair.candidate().poLineId());
                lineVats.add(new TaxCheckApi.LineVat(
                        pair.invoiceLine().id(),
                        pair.candidate().poLineId(),
                        pair.invoiceLine().vatRate(),
                        poLineInfo != null ? poLineInfo.vatRate() : null
                ));
            }
            List<MatchExceptionDto> vatExceptions = taxCheckApi.checkVatRatesAndRecord(
                    invoiceId, savedMatch.getId(), lineVats
            );
            allExceptions.addAll(vatExceptions);
            if (vatExceptions.isEmpty() && reservedByInvoiceLine.size() == pendingLines.size()) {
                closableTypes.add(ExceptionType.TAX_RATE_MISMATCH);
            }
        }

        // 7. Ghi các ngoại lệ phi dung sai (MISSING_PO, MISSING_GRN, CAPACITY_EXCEEDED, CURRENCY_MISMATCH)
        if (!nonVarianceCommands.isEmpty()) {
            UUID matchIdRef = savedMatch != null ? savedMatch.getId() : null;
            List<CreateMatchExceptionCommand> finalizedCommands = nonVarianceCommands.stream()
                    .map(cmd -> matchIdRef == null ? cmd : new CreateMatchExceptionCommand(
                            cmd.invoiceId(),
                            cmd.invoiceLineId(),
                            cmd.poLineId(),
                            matchIdRef,
                            cmd.exceptionType(),
                            cmd.message(),
                            cmd.details()
                    ))
                    .toList();
            allExceptions.addAll(exceptionFactoryService.createBatchIdempotent(finalizedCommands));
        }

        // 8. Gộp thêm mọi ngoại lệ OPEN chưa được kiểm tra lại để không bỏ sót hoặc auto-waive nhầm
        List<MatchExceptionDto> unverifiedOpenExceptions = existingOpen.stream()
                .filter(ex -> !closableTypes.contains(ex.exceptionType()))
                .toList();

        Set<UUID> seenExceptionIds = new LinkedHashSet<>();
        List<MatchExceptionDto> unresolvedExceptions =
                new ArrayList<>(allExceptions.size() + unverifiedOpenExceptions.size());
        for (MatchExceptionDto ex : allExceptions) {
            if (ex.id() == null || seenExceptionIds.add(ex.id())) {
                unresolvedExceptions.add(ex);
            }
        }
        for (MatchExceptionDto ex : unverifiedOpenExceptions) {
            if (ex.id() == null || seenExceptionIds.add(ex.id())) {
                unresolvedExceptions.add(ex);
            }
        }

        boolean hasExceptions = !unresolvedExceptions.isEmpty()
                || (savedMatch != null && savedMatch.isHasVarianceException());
        InvoiceLifecycleSnapshot finalInvoice;
        if (hasExceptions) {
            // Ngoại lệ của lần chạy trước mà lần này đã kiểm tra lại và không còn thấy thì đóng, tránh chặn duyệt oan
            List<UUID> obsoleteIds = existingOpen.stream()
                    .filter(ex -> closableTypes.contains(ex.exceptionType()))
                    .map(MatchExceptionDto::id)
                    .filter(id -> !seenExceptionIds.contains(id))
                    .toList();
            exceptionFactoryService.waiveOpenExceptions(
                    obsoleteIds, triggeredBy, "Không còn xuất hiện ở lần đối chiếu mới nhất"
            );

            String summaryReason = buildExceptionSummaryReason(unresolvedExceptions);
            finalInvoice = invoiceLifecycleApi.completeMatching(invoiceId, true, summaryReason);
        } else {
            matchingExceptionEvaluator.finalizeCleanInvoiceMatch(invoiceId, triggeredBy, closableTypes);
            finalInvoice = invoiceLifecycleApi.completeMatching(invoiceId, false, null);
        }

        int capacityExceededCount = countByType(unresolvedExceptions, ExceptionType.CAPACITY_EXCEEDED);
        int missingPoCount = countByType(unresolvedExceptions, ExceptionType.MISSING_PO);
        int missingGrnCount = countByType(unresolvedExceptions, ExceptionType.MISSING_GRN);
        int varianceCount = countByType(unresolvedExceptions, ExceptionType.QTY_VARIANCE)
                + countByType(unresolvedExceptions, ExceptionType.PRICE_VARIANCE)
                + countByType(unresolvedExceptions, ExceptionType.AMOUNT_VARIANCE);

        return new MatchRunResponse(
                invoiceId,
                finalInvoice.status(),
                finalInvoice.version(),
                savedMatch != null ? savedMatch.toProposal() : null,
                List.copyOf(unresolvedExceptions),
                pendingLines.size(),
                reservedPairs.size(),
                capacityExceededCount,
                missingPoCount,
                missingGrnCount,
                varianceCount,
                overallConfidence,
                Instant.now()
        );
    }

    private MatchRunResponse completeWithBlockingExceptions(
            UUID invoiceId,
            int pendingLinesCount,
            List<MatchExceptionDto> blockingExceptions
    ) {
        String summaryReason = buildExceptionSummaryReason(blockingExceptions);
        InvoiceLifecycleSnapshot finalInvoice = invoiceLifecycleApi.completeMatching(
                invoiceId, true, summaryReason
        );
        return new MatchRunResponse(
                invoiceId,
                finalInvoice.status(),
                finalInvoice.version(),
                null,
                List.copyOf(blockingExceptions),
                pendingLinesCount,
                0,
                0,
                0,
                0,
                0,
                ZERO,
                Instant.now()
        );
    }

    // TODO: đối chiếu tên accessor & kiểu trả về của PurchaseOrderInfo (nếu là String thì bỏ .name())
    private static CurrencyCode resolvePoCurrency(PurchaseOrderInfo poInfo) {
        if (poInfo == null || poInfo.currencyCode() == null || poInfo.currencyCode().isBlank()) {
            return null;
        }
        return CurrencyCode.valueOf(poInfo.currencyCode().trim());
    }

    private static CreateMatchExceptionCommand buildCurrencyMismatchCommand(
            UUID invoiceId,
            String poNumber,
            CurrencyCode expectedPoCurrency,
            CurrencyCode actualInvoiceCurrency
    ) {
        String message = poNumber != null
                ? String.format(
                        "Loại tiền tệ hóa đơn (%s) không khớp với đơn đặt hàng %s (%s)",
                        actualInvoiceCurrency.name(), poNumber, expectedPoCurrency.name()
                )
                : String.format(
                        "Loại tiền tệ hóa đơn (%s) không khớp với đơn đặt hàng (%s)",
                        actualInvoiceCurrency.name(), expectedPoCurrency.name()
                );

        return new CreateMatchExceptionCommand(
                invoiceId,
                null,
                null,
                null,
                ExceptionType.CURRENCY_MISMATCH,
                message,
                ExceptionDetailsStandard.taxMismatchDetails(
                        "currency",
                        expectedPoCurrency.name(),
                        actualInvoiceCurrency.name()
                )
        );
    }

    private CreateMatchExceptionCommand toExceptionCommand(InvoiceInfo invoice, LineIssue issue) {
        InvoiceLineInfo line = issue.invoiceLine();
        PoLineCandidateResult ref = issue.referenceCandidate();

        return switch (issue.type()) {
            case MISSING_PO -> new CreateMatchExceptionCommand(
                    invoice.id(),
                    line.id(),
                    null,
                    null,
                    ExceptionType.MISSING_PO,
                    issue.message(),
                    ExceptionDetailsStandard.missingPoDetails(
                            invoice.supplierId(),
                            invoice.invoiceSeries() + "-" + invoice.invoiceNumber(),
                            line.itemCode(),
                            issue.requestedQty()
                    )
            );
            case MISSING_GRN -> new CreateMatchExceptionCommand(
                    invoice.id(),
                    line.id(),
                    ref != null ? ref.poLineId() : null,
                    null,
                    ExceptionType.MISSING_GRN,
                    issue.message(),
                    ExceptionDetailsStandard.missingGrnDetails(
                            ref != null ? ref.poId() : null,
                            ref != null ? ref.poLineId() : null,
                            issue.requestedQty(),
                            ref != null ? ref.totalReceivedGrnQty() : ZERO,
                            issue.availableQty()
                    )
            );
            case QTY_VARIANCE -> new CreateMatchExceptionCommand(
                    invoice.id(),
                    line.id(),
                    ref != null ? ref.poLineId() : null,
                    null,
                    ExceptionType.QTY_VARIANCE,
                    issue.message(),
                    ExceptionDetailsStandard.varianceDetails(
                            "QUANTITY",
                            issue.availableQty(),
                            issue.requestedQty(),
                            issue.requestedQty().subtract(issue.availableQty()),
                            issue.requestedQty().subtract(issue.availableQty())
                                    .multiply(new BigDecimal("100"))
                                    .divide(issue.availableQty(), 4, ROUNDING),
                            null,
                            null
                    )
            );
            case CAPACITY_EXCEEDED -> new CreateMatchExceptionCommand(
                    invoice.id(),
                    line.id(),
                    ref != null ? ref.poLineId() : null,
                    null,
                    ExceptionType.CAPACITY_EXCEEDED,
                    issue.message(),
                    buildCapacityDetails(
                            ref != null ? ref.poId() : null,
                            ref != null ? ref.poLineId() : null,
                            issue.requestedQty(),
                            null,
                            issue.availableQty(),
                            ref != null ? ref.remainingCapacityAmount() : null,
                            issue.message()
                    )
            );
        };
    }

    private static CreateMatchExceptionCommand buildExhaustedPoCommand(
            UUID invoiceId, LineIssue issue, PoLineCandidateInfo exhausted
    ) {
        String msg = String.format(
                "Dòng %d (%s) cần %s nhưng PO %s đã dùng hết hạn mức",
                issue.invoiceLine().lineNo(), issue.invoiceLine().itemCode(),
                issue.requestedQty().toPlainString(), exhausted.poNumber()
        );
        return new CreateMatchExceptionCommand(
                invoiceId,
                issue.invoiceLine().id(),
                exhausted.poLineId(),
                null,
                ExceptionType.CAPACITY_EXCEEDED,
                msg,
                buildCapacityDetails(
                        exhausted.poId(), exhausted.poLineId(), issue.requestedQty(), null,
                        exhausted.remainingCapacityQty(), exhausted.remainingCapacityAmount(), msg
                )
        );
    }

    private CreateMatchExceptionCommand buildReservationFailureCommand(
            UUID invoiceId,
            PlannedPair pair,
            LineReservationResult res
    ) {
        CapacitySnapshot snap = res.currentCapacity();
        ExceptionType type = res.status() == ReservationStatus.NOT_FOUND
                ? ExceptionType.MISSING_PO
                : ExceptionType.CAPACITY_EXCEEDED;

        String msg = res.reason() != null && !res.reason().isBlank()
                ? res.reason()
                : String.format(
                        "Không thể giữ chỗ hạn mức cho dòng %d (PO line %s)",
                        pair.invoiceLine().lineNo(), pair.candidate().poLineId()
                );

        return new CreateMatchExceptionCommand(
                invoiceId,
                pair.invoiceLine().id(),
                pair.candidate().poLineId(),
                null,
                type,
                msg,
                buildCapacityDetails(
                        pair.candidate().poId(),
                        pair.candidate().poLineId(),
                        res.requestedQty(),
                        res.requestedAmount(),
                        snap != null ? snap.remainingQty() : null,
                        snap != null ? snap.remainingAmount() : null,
                        msg
                )
        );
    }

    private static Map<String, Object> buildCapacityDetails(
            UUID poId,
            UUID poLineId,
            BigDecimal requestedQty,
            BigDecimal requestedAmount,
            BigDecimal availableQty,
            BigDecimal availableAmount,
            String reason
    ) {
        return ExceptionDetailsStandard.capacityExceededDetails(
                poId, poLineId, availableQty, requestedQty, availableAmount, requestedAmount, reason
        );
    }

    private static int countByType(List<MatchExceptionDto> list, ExceptionType type) {
        return (int) list.stream().filter(e -> e.exceptionType() == type).count();
    }

    private static String buildExceptionSummaryReason(List<MatchExceptionDto> exceptions) {
        if (exceptions.isEmpty()) {
            return "Phát hiện chênh lệch dung sai khi đối chiếu tự động";
        }
        Set<String> types = new LinkedHashSet<>();
        for (MatchExceptionDto ex : exceptions) {
            types.add(ex.exceptionType().name());
        }
        String summary = String.format(
                "Phát hiện %d ngoại lệ khi đối chiếu tự động: %s",
                exceptions.size(),
                String.join(", ", types)
        );
        return summary.length() > MAX_SUMMARY_REASON_LEN
                ? summary.substring(0, MAX_SUMMARY_REASON_LEN)
                : summary;
    }
}