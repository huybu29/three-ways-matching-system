package com.tmw.backend.matching.run;

import com.tmw.backend.allocation.api.AllocationLineRequest;
import com.tmw.backend.allocation.api.CapacityReservationApi;
import com.tmw.backend.allocation.api.CapacityReservationApi.ReservationOutcome;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceLifecycleApi;
import com.tmw.backend.invoice.api.InvoiceLifecycleSnapshot;
import com.tmw.backend.invoice.api.InvoiceLineAllocationRequest;
import com.tmw.backend.invoice.api.InvoiceMatchingQueryApi;
import com.tmw.backend.invoice.api.InvoiceMatchingQueryApi.InvoiceForMatching;
import com.tmw.backend.masterdata.api.ToleranceEvaluation;
import com.tmw.backend.masterdata.api.ToleranceEvaluationApi;
import com.tmw.backend.matchexception.api.CreateMatchExceptionCommand;
import com.tmw.backend.matchexception.api.ExceptionDetailsStandard;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matching.api.MatchSource;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.matching.api.MatchType;
import com.tmw.backend.matching.candidate.CandidateFinder;
import com.tmw.backend.matching.candidate.CandidateSearchCriteria;
import com.tmw.backend.matching.candidate.PoLineCandidateResult;
import com.tmw.backend.matching.entity.Match;
import com.tmw.backend.matching.entity.MatchLine;
import com.tmw.backend.matching.repository.MatchProposalRepository;
import com.tmw.backend.matching.run.MatchAllocationPlanner.LineToPlan;
import com.tmw.backend.matching.run.MatchAllocationPlanner.Plan;
import com.tmw.backend.matching.run.MatchAllocationPlanner.PlannedAllocation;
import com.tmw.backend.matching.run.MatchAllocationPlanner.Shortage;
import com.tmw.backend.matching.run.MatchAllocationPlanner.ShortageReason;
import com.tmw.backend.matching.variance.VarianceCalculator;
import com.tmw.backend.matching.variance.VarianceResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * POST /invoices/{invoiceId}/match-runs – đối chiếu tự động một hóa đơn (BE-5, giai đoạn 3).
 *
 * <p>Toàn bộ chạy trong MỘT transaction. Thứ tự khóa: hóa đơn (FOR UPDATE NOWAIT, BE-4) rồi các dòng
 * po_line_capacity theo po_line_id tăng dần (BE-3). Lỗi bất ngờ giữa chừng làm rollback cả lượt chạy, nên
 * hóa đơn không bao giờ bị kẹt ở MATCHING.</p>
 *
 * <p>Thiếu hạn mức / thiếu GRN / không có ứng viên KHÔNG làm hỏng lượt chạy: phần thiếu được ghi thành
 * MatchException (CAPACITY_EXCEEDED, MISSING_GRN, NO_CANDIDATE_PO) và các dòng khác vẫn được xử lý. Giữ chỗ
 * dùng CapacityReservationApi.tryReserveBatch, không ném lỗi khi vượt hạn mức, nên transaction PostgreSQL
 * không bị đánh dấu rollback-only.</p>
 */
@Service
@RequiredArgsConstructor
public class MatchRunService {

    private static final int MAX_CANDIDATES_PER_LINE = 20;
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final EnumSet<MatchStatus> ACTIVE = EnumSet.of(MatchStatus.PROPOSED, MatchStatus.APPROVED);

    private final InvoiceLifecycleApi invoiceLifecycleApi;
    private final InvoiceMatchingQueryApi invoiceMatchingQueryApi;
    private final CandidateFinder candidateFinder;
    private final CapacityReservationApi capacityReservationApi;
    private final ToleranceEvaluationApi toleranceEvaluationApi;
    private final ExceptionFactoryService exceptionFactoryService;
    private final MatchProposalRepository matchRepository;
    private final VarianceCalculator varianceCalculator;

    @Transactional
    public MatchRunResult run(UUID invoiceId, UUID actorId) {
        if (invoiceId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "invoiceId không được để trống");
        }
        if (actorId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "Không xác định được người chạy đối chiếu");
        }

        // 1. Khóa hóa đơn. Lần chạy đồng thời thứ hai trên cùng hóa đơn nhận 409 (NOWAIT, BE-4).
        invoiceLifecycleApi.lockForMatching(invoiceId);
        InvoiceForMatching invoice = invoiceMatchingQueryApi.getForMatching(invoiceId);

        if (matchRepository.existsByInvoiceIdAndStatusIn(invoiceId, ACTIVE)) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION,
                    "Hóa đơn đã có đề xuất đối chiếu đang hoạt động (PROPOSED/APPROVED). Hãy hủy đề xuất cũ trước khi chạy lại.");
        }
        List<InvoiceMatchingQueryApi.Line> openLines = invoice.lines().stream()
                .filter(l -> l.unmatchedQty() != null && l.unmatchedQty().signum() > 0)
                .toList();
        if (openLines.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Hóa đơn không còn dòng nào cần đối chiếu");
        }

        // 2. RECEIVED → MATCHING (BE-4 từ chối nếu không ở RECEIVED)
        invoiceLifecycleApi.startMatching(invoiceId);

        // 3. Chính sách: có bắt buộc GRN không (hỏi BE-2 với grnPresent = false)
        ToleranceEvaluation policyProbe = toleranceEvaluationApi.evaluate(
                invoice.supplierId(), null, invoice.total(), ZERO, ZERO, ZERO, false);
        boolean requireGrn = !policyProbe.grnRequirementMet();

        // 4. Ứng viên cho từng dòng (requireGrn = false để vẫn thấy dòng PO chưa nhận hàng → MISSING_GRN)
        List<LineToPlan> toPlan = new ArrayList<>(openLines.size());
        for (InvoiceMatchingQueryApi.Line line : openLines) {
            List<PoLineCandidateResult> candidates = findCandidatesWithFallback(invoice, line);
            toPlan.add(new LineToPlan(line.invoiceLineId(), line.lineNo(), line.unmatchedQty(), line.unitPrice(), candidates));
        }

        // 5. Phân bổ (một-nhiều, nhiều-một, nhiều GRN)
        Plan plan = MatchAllocationPlanner.plan(toPlan, requireGrn);
        List<Shortage> shortages = new ArrayList<>(plan.shortages());

        // 6. Giữ chỗ thật, không ném lỗi khi vượt hạn mức
        List<PlannedAllocation> accepted = new ArrayList<>();
        if (!plan.allocations().isEmpty()) {
            List<AllocationLineRequest> requests = plan.allocations().stream()
                    .map(a -> new AllocationLineRequest(a.candidate().poLineId(), a.qty(), lineAmount(a),
                            a.matchType() == MatchType.THREE_WAY))
                    .toList();
            List<ReservationOutcome> outcomes = capacityReservationApi.tryReserveBatch(requests);
            for (int i = 0; i < outcomes.size(); i++) {
                PlannedAllocation allocation = plan.allocations().get(i);
                ReservationOutcome outcome = outcomes.get(i);
                if (outcome.reserved()) {
                    accepted.add(allocation);
                } else {
                    shortages.add(new Shortage(allocation.invoiceLineId(), allocation.invoiceLineNo(), allocation.qty(),
                            ReservationOutcome.GRN_CAPACITY.equals(outcome.reason())
                                    ? ShortageReason.MISSING_GRN : ShortageReason.PO_CAPACITY));
                }
            }
        }

        // 7. Cập nhật matched_qty của dòng hóa đơn (BE-4, cùng transaction)
        if (!accepted.isEmpty()) {
            Map<UUID, BigDecimal> qtyByInvoiceLine = new LinkedHashMap<>();
            accepted.forEach(a -> qtyByInvoiceLine.merge(a.invoiceLineId(), a.qty(), BigDecimal::add));
            invoiceLifecycleApi.reserveMatchedQuantities(invoiceId, qtyByInvoiceLine.entrySet().stream()
                    .map(e -> new InvoiceLineAllocationRequest(e.getKey(), e.getValue()))
                    .toList());
        }

        // 8. Tạo Match AUTO: chênh lệch + dung sai + điểm tin cậy từng dòng
        List<CreateMatchExceptionCommand> exceptionCommands = new ArrayList<>();
        Match match = null;
        if (!accepted.isEmpty()) {
            CurrencyCode currency = parseCurrency(invoice.currency());
            match = new Match(invoiceId, MatchSource.AUTO, policyProbe.policyId(), weightedConfidence(accepted), actorId);
            List<PendingVarianceException> pending = new ArrayList<>();
            accepted.sort(Comparator.comparingInt(PlannedAllocation::invoiceLineNo));
            for (PlannedAllocation a : accepted) {
                PoLineCandidateResult c = a.candidate();
                MatchLine line = new MatchLine(a.invoiceLineId(), c.poId(), c.poLineId(), a.grnLineId(), a.matchType(),
                        a.qty(), a.invoiceUnitPrice(), c.unitPrice());
                // Phần ghép luôn nằm trong số tham chiếu khả dụng → so sánh với chính nó (lệch SL = 0);
                // phần thiếu được ghi riêng thành MISSING_GRN / CAPACITY_EXCEEDED.
                VarianceResult variance = varianceCalculator.calculate(a.qty(), a.qty(), a.invoiceUnitPrice(),
                        c.unitPrice(), currency, currency);
                ToleranceEvaluation tolerance = toleranceEvaluationApi.evaluate(invoice.supplierId(), null, invoice.total(),
                        variance.qtyVariancePct(), variance.priceVariancePct(), variance.amountVariance(),
                        !requireGrn || a.grnLineId() != null);
                line.applyVariance(variance, tolerance.withinTolerance());
                line.assignConfidenceScore(c.confidence().overallScore());
                match.addLine(line);
                if (!tolerance.withinTolerance()) {
                    pending.add(new PendingVarianceException(a, variance, tolerance));
                }
            }
            match.recalculateSummary();
            match.markReserved();
            match = matchRepository.saveAndFlush(match);

            for (PendingVarianceException p : pending) {
                exceptionCommands.addAll(varianceExceptions(invoiceId, match.getId(), p));
            }
        }

        // 9. Ngoại lệ cho phần không ghép được
        UUID matchId = match == null ? null : match.getId();
        for (Shortage s : mergeShortages(shortages)) {
            exceptionCommands.add(shortageException(invoice, matchId, s, toPlan));
        }
        List<MatchExceptionDto> exceptions = exceptionCommands.isEmpty()
                ? List.of()
                : exceptionFactoryService.createBatchIdempotent(exceptionCommands);

        // 10. MATCHING → MATCHED (không ngoại lệ) hoặc EXCEPTION
        boolean hasExceptions = !exceptionCommands.isEmpty();
        InvoiceLifecycleSnapshot finalState = invoiceLifecycleApi.completeMatching(invoiceId, hasExceptions,
                hasExceptions ? "Auto-Match phát sinh " + exceptionCommands.size() + " ngoại lệ" : null);

        return new MatchRunResult(
                invoiceId,
                finalState.status(),
                match == null ? null : match.toProposal(),
                exceptions,
                requireGrn
        );
    }

    // ------------------------------------------------------------------ helpers

    private record PendingVarianceException(PlannedAllocation allocation, VarianceResult variance, ToleranceEvaluation tolerance) {
    }

    /**
     * Gợi ý PO trên hóa đơn / dòng hóa đơn là BỘ LỌC CỨNG trong truy vấn ứng viên. Để gợi ý sai hoặc dòng PO
     * được gợi ý đã hết hạn mức không làm mất ứng viên hợp lệ, tìm lùi dần:
     * gợi ý dòng PO → gợi ý PO → chỉ theo NCC + mã hàng. Bậc đầu tiên có kết quả được dùng.
     */
    private List<PoLineCandidateResult> findCandidatesWithFallback(
            InvoiceForMatching invoice, InvoiceMatchingQueryApi.Line line
    ) {
        List<UUID[]> tiers = new ArrayList<>();
        if (line.poLineIdHint() != null) {
            tiers.add(new UUID[]{invoice.purchaseOrderIdHint(), line.poLineIdHint()});
        }
        if (invoice.purchaseOrderIdHint() != null) {
            tiers.add(new UUID[]{invoice.purchaseOrderIdHint(), null});
        }
        tiers.add(new UUID[]{null, null});
        for (UUID[] tier : tiers) {
            List<PoLineCandidateResult> found = candidateFinder.findCandidates(new CandidateSearchCriteria(
                    tier[0],
                    null,
                    tier[1],
                    invoice.supplierId(),
                    line.itemCode(),
                    null,
                    invoice.issueDate(),
                    line.unitPrice(),
                    line.unmatchedQty(),
                    null,
                    null,
                    false,
                    MAX_CANDIDATES_PER_LINE
            ));
            if (!found.isEmpty()) {
                return found;
            }
        }
        return List.of();
    }

    /** Thành tiền giữ chỗ = SL × đơn giá hóa đơn (cùng quy ước với ManualMatchService / MatchLine.matchedAmount). */
    private static BigDecimal lineAmount(PlannedAllocation a) {
        return a.qty().multiply(a.invoiceUnitPrice()).setScale(4, RoundingMode.HALF_UP);
    }

    /** Điểm Match = trung bình điểm các dòng, có trọng số theo thành tiền ghép. */
    static BigDecimal weightedConfidence(List<PlannedAllocation> accepted) {
        BigDecimal weightSum = BigDecimal.ZERO;
        BigDecimal scoreSum = BigDecimal.ZERO;
        for (PlannedAllocation a : accepted) {
            BigDecimal weight = lineAmount(a);
            if (weight.signum() == 0) {
                weight = a.qty();
            }
            weightSum = weightSum.add(weight);
            scoreSum = scoreSum.add(a.candidate().confidence().overallScore().multiply(weight));
        }
        if (weightSum.signum() == 0) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        return scoreSum.divide(weightSum, 4, RoundingMode.HALF_UP);
    }

    /** Gộp các phần thiếu cùng dòng hóa đơn và cùng lý do (vd. nhiều cặp bị từ chối khi giữ chỗ). */
    static List<Shortage> mergeShortages(List<Shortage> shortages) {
        Map<String, Shortage> merged = new LinkedHashMap<>();
        for (Shortage s : shortages) {
            merged.merge(s.invoiceLineId() + ":" + s.reason(), s, (x, y) ->
                    new Shortage(x.invoiceLineId(), x.invoiceLineNo(), x.missingQty().add(y.missingQty()), x.reason()));
        }
        return new ArrayList<>(merged.values());
    }

    private static List<CreateMatchExceptionCommand> varianceExceptions(UUID invoiceId, UUID matchId, PendingVarianceException p) {
        List<CreateMatchExceptionCommand> commands = new ArrayList<>();
        PlannedAllocation a = p.allocation();
        PoLineCandidateResult c = a.candidate();
        VarianceResult v = p.variance();
        ToleranceEvaluation t = p.tolerance();
        if (!t.priceWithinTolerance()) {
            commands.add(new CreateMatchExceptionCommand(invoiceId, a.invoiceLineId(), c.poLineId(), matchId,
                    ExceptionType.PRICE_VARIANCE,
                    String.format("Dòng HĐ %d: đơn giá %s lệch %s%% so với PO %s (%s), vượt dung sai",
                            a.invoiceLineNo(), a.invoiceUnitPrice().stripTrailingZeros().toPlainString(),
                            v.priceVariancePct().stripTrailingZeros().toPlainString(), c.poNumber(),
                            c.unitPrice().stripTrailingZeros().toPlainString()),
                    ExceptionDetailsStandard.varianceDetails("PRICE", c.unitPrice(), a.invoiceUnitPrice(),
                            v.priceVariance(), v.priceVariancePct(), null, t.policyId())));
        }
        if (!t.amountWithinTolerance()) {
            commands.add(new CreateMatchExceptionCommand(invoiceId, a.invoiceLineId(), c.poLineId(), matchId,
                    ExceptionType.AMOUNT_VARIANCE,
                    String.format("Dòng HĐ %d: thành tiền lệch %s so với PO %s, vượt dung sai",
                            a.invoiceLineNo(), v.amountVariance().stripTrailingZeros().toPlainString(), c.poNumber()),
                    ExceptionDetailsStandard.varianceDetails("AMOUNT", null, null, v.amountVariance(), null, null,
                            t.policyId())));
        }
        if (!t.qtyWithinTolerance()) {
            commands.add(new CreateMatchExceptionCommand(invoiceId, a.invoiceLineId(), c.poLineId(), matchId,
                    ExceptionType.QTY_VARIANCE,
                    String.format("Dòng HĐ %d: số lượng lệch %s%% so với PO %s, vượt dung sai",
                            a.invoiceLineNo(), v.qtyVariancePct() == null ? "?" : v.qtyVariancePct().stripTrailingZeros().toPlainString(),
                            c.poNumber()),
                    ExceptionDetailsStandard.varianceDetails("QTY", a.referenceQty(), a.qty(), v.qtyVariance(),
                            v.qtyVariancePct(), null, t.policyId())));
        }
        return commands;
    }

    private static CreateMatchExceptionCommand shortageException(
            InvoiceForMatching invoice, UUID matchId, Shortage s, List<LineToPlan> toPlan
    ) {
        InvoiceMatchingQueryApi.Line invoiceLine = invoice.lines().stream()
                .filter(l -> l.invoiceLineId().equals(s.invoiceLineId())).findFirst().orElseThrow();
        List<PoLineCandidateResult> candidates = toPlan.stream()
                .filter(l -> l.invoiceLineId().equals(s.invoiceLineId())).findFirst()
                .map(LineToPlan::rankedCandidates).orElse(List.of());
        PoLineCandidateResult best = candidates.isEmpty() ? null : candidates.get(0);
        String qty = s.missingQty().stripTrailingZeros().toPlainString();

        return switch (s.reason()) {
            case NO_CANDIDATE -> new CreateMatchExceptionCommand(invoice.invoiceId(), s.invoiceLineId(), null, matchId,
                    ExceptionType.NO_CANDIDATE_PO,
                    String.format("Dòng HĐ %d (%s): không tìm thấy dòng PO đang mở còn hạn mức cho %s đơn vị",
                            s.invoiceLineNo(), invoiceLine.itemCode(), qty),
                    ExceptionDetailsStandard.missingPoDetails(invoice.supplierId(), null, invoiceLine.itemCode(),
                            s.missingQty()));
            case MISSING_GRN -> new CreateMatchExceptionCommand(invoice.invoiceId(), s.invoiceLineId(),
                    best == null ? null : best.poLineId(), matchId,
                    ExceptionType.MISSING_GRN,
                    String.format("Dòng HĐ %d (%s): còn %s đơn vị chưa có phiếu nhập kho (GRN) để đối chiếu 3 chiều",
                            s.invoiceLineNo(), invoiceLine.itemCode(), qty),
                    ExceptionDetailsStandard.missingGrnDetails(best == null ? null : best.poId(),
                            best == null ? null : best.poLineId(), s.missingQty(),
                            best == null ? null : best.totalReceivedGrnQty(),
                            best == null ? null : best.remainingGrnQty()));
            case PO_CAPACITY -> {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("missing_qty", s.missingQty());
                if (best != null) {
                    details.put("po_id", best.poId());
                    details.put("po_line_id", best.poLineId());
                    details.put("po_remaining_qty", best.remainingCapacityQty());
                }
                yield new CreateMatchExceptionCommand(invoice.invoiceId(), s.invoiceLineId(),
                        best == null ? null : best.poLineId(), matchId,
                        ExceptionType.CAPACITY_EXCEEDED,
                        String.format("Dòng HĐ %d (%s): vượt hạn mức PO, còn thiếu %s đơn vị",
                                s.invoiceLineNo(), invoiceLine.itemCode(), qty),
                        details);
            }
        };
    }

    private static CurrencyCode parseCurrency(String code) {
        if (code == null) {
            return CurrencyCode.VND;
        }
        try {
            return CurrencyCode.valueOf(code);
        } catch (IllegalArgumentException e) {
            return CurrencyCode.VND;
        }
    }
}
