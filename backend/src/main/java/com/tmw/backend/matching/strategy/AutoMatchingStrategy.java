package com.tmw.backend.matching.strategy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import org.springframework.stereotype.Component;

import static com.tmw.backend.common.decimal.DecimalScales.MONEY_SCALE;
import static com.tmw.backend.common.decimal.DecimalScales.PCT_SCALE;
import static com.tmw.backend.common.decimal.DecimalScales.QTY_SCALE;
import static com.tmw.backend.common.decimal.DecimalScales.ROUNDING;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceLineInfo;
import com.tmw.backend.matching.api.MatchSource;
import com.tmw.backend.matching.api.MatchType;
import com.tmw.backend.matching.candidate.GrnLineAvailability;
import com.tmw.backend.matching.candidate.PoLineCandidateResult;
import com.tmw.backend.matching.scoring.ConfidenceBreakdown;
import com.tmw.backend.matching.scoring.ConfidenceInput;
import com.tmw.backend.matching.scoring.ConfidenceScorer;
import com.tmw.backend.matching.variance.VarianceCalculator;
import com.tmw.backend.matching.variance.VarianceResult;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class AutoMatchingStrategy implements MatchingStrategy {

    private static final BigDecimal ZERO_QTY = BigDecimal.ZERO.setScale(QTY_SCALE, ROUNDING);
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final VarianceCalculator varianceCalculator;
    private final ConfidenceScorer confidenceScorer;

    public record LineCandidateBundle(
            InvoiceLineInfo invoiceLine,
            List<PoLineCandidateResult> candidates
    ) {
    }

    public record PlannedPair(
            InvoiceLineInfo invoiceLine,
            PoLineCandidateResult candidate,
            UUID grnLineId,
            MatchType matchType,
            BigDecimal matchedQty,
            BigDecimal poLineAmount
    ) {
    }

    public enum LineIssueType {
        MISSING_PO,
        MISSING_GRN,
        QTY_VARIANCE,
        CAPACITY_EXCEEDED
    }

    public record LineIssue(
            InvoiceLineInfo invoiceLine,
            LineIssueType type,
            PoLineCandidateResult referenceCandidate,
            BigDecimal requestedQty,
            BigDecimal availableQty,
            String message
    ) {
    }

    public record AllocationPlan(
            List<PlannedPair> pairs,
            List<LineIssue> issues
    ) {
    }

    @Override
    public String strategyName() {
        return "AUTO_GREEDY_FIFO_MULTI_PO_MULTI_GRN";
    }

    @Override
    public boolean supports(MatchSource source) {
        return source == MatchSource.AUTO;
    }

    @Override
    public List<ProposedMatchLine> match(MatchingContext context) {
        if (context == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "MatchingContext không được null");
        }
        if (context.invoiceLines() == null || context.poLines() == null) {
            return List.of();
        }

        Map<UUID, BigDecimal> remainingPoCap = new HashMap<>();
        Map<UUID, BigDecimal> remainingGrn = new HashMap<>();
        for (MatchingContext.PoLineCandidate po : context.poLines()) {
            remainingPoCap.put(po.poLineId(), safeNonNegative(po.remainingCapacityQty()));
            remainingGrn.put(po.poLineId(), safeNonNegative(po.receivedQty()));
        }

        boolean requireGrn = context.tolerance() != null && context.tolerance().requireGrn();
        BigDecimal priceTol = context.tolerance() != null ? context.tolerance().priceTolerancePct() : BigDecimal.ZERO;
        BigDecimal qtyTol = context.tolerance() != null ? context.tolerance().qtyTolerancePct() : BigDecimal.ZERO;

        List<ProposedMatchLine> proposed = new ArrayList<>();
        for (MatchingContext.InvoiceLineCandidate invLine : context.invoiceLines()) {
            BigDecimal need = safeNonNegative(invLine.unmatchedQty());
            if (need.signum() <= 0) {
                continue;
            }

            List<MatchingContext.PoLineCandidate> eligible = context.poLines().stream()
                    .filter(po -> sameItem(invLine.itemCode(), po.itemCode()))
                    .filter(po -> remainingPoCap.getOrDefault(po.poLineId(), ZERO_QTY).signum() > 0)
                    .filter(po -> !requireGrn || remainingGrn.getOrDefault(po.poLineId(), ZERO_QTY).signum() > 0)
                    .toList();

            BigDecimal totalAvail = eligible.stream()
                    .map(po -> requireGrn
                            ? remainingPoCap.get(po.poLineId()).min(remainingGrn.get(po.poLineId()))
                            : remainingPoCap.get(po.poLineId()))
                    .reduce(ZERO_QTY, BigDecimal::add);

            if (totalAvail.compareTo(need) < 0) {
                continue;
            }

            for (MatchingContext.PoLineCandidate po : eligible) {
                if (need.signum() <= 0) {
                    break;
                }
                BigDecimal poCap = remainingPoCap.get(po.poLineId());
                BigDecimal grnCap = remainingGrn.get(po.poLineId());
                BigDecimal available = requireGrn ? poCap.min(grnCap) : poCap;
                if (available.signum() <= 0) {
                    continue;
                }

                BigDecimal take = need.min(available).setScale(QTY_SCALE, ROUNDING);
                remainingPoCap.put(po.poLineId(), poCap.subtract(take));
                UUID grnLineId = grnCap.signum() > 0 ? po.latestGrnLineId() : null;
                if (grnLineId != null) {
                    remainingGrn.put(po.poLineId(), grnCap.subtract(take).max(ZERO_QTY));
                }

                MatchType matchType = grnLineId != null ? MatchType.THREE_WAY : MatchType.TWO_WAY;
                VarianceResult variance = varianceCalculator.calculate(
                        take,
                        take,
                        invLine.unitPrice(),
                        po.unitPrice(),
                        context.currency(),
                        null
                );
                boolean withinTol = context.tolerance() == null
                        || varianceCalculator.isWithinTolerance(variance, context.tolerance());

                ConfidenceBreakdown breakdown = confidenceScorer.score(new ConfidenceInput(
                        context.invoicePoIdReference(),
                        invLine.poLineIdHint(),
                        po.poId(),
                        po.poLineId(),
                        context.invoiceSupplierId(),
                        po.supplierId(),
                        invLine.itemCode(),
                        po.itemCode(),
                        variance.priceVariancePct(),
                        priceTol,
                        variance.qtyVariancePct(),
                        qtyTol
                ));

                proposed.add(new ProposedMatchLine(
                        invLine.invoiceLineId(),
                        po.poId(),
                        po.poLineId(),
                        grnLineId,
                        matchType,
                        take,
                        invLine.unitPrice(),
                        po.unitPrice(),
                        variance,
                        withinTol,
                        breakdown
                ));
                need = need.subtract(take);
            }
        }
        return List.copyOf(proposed);
    }

    /**
     * Lập kế hoạch phân bổ đầy đủ cho BE-5:
     * - Hỗ trợ 1-n (1 dòng hóa đơn -> nhiều PO / PO line)
     * - Hỗ trợ n-1 (nhiều dòng hóa đơn -> 1 PO line, theo dõi sổ cái cục bộ tránh đặt trùng)
     * - Hỗ trợ giao hàng nhiều đợt (1 dòng hóa đơn -> nhiều GRN line từng phần của cùng 1 PO line, FIFO)
     * - Phân biệt rõ MISSING_PO, CAPACITY_EXCEEDED và MISSING_GRN; không làm hỏng transaction PostgreSQL.
     */
    public AllocationPlan planAllocations(List<LineCandidateBundle> bundles, boolean requireGrn) {
        return planAllocations(bundles, invoiceLine -> requireGrn);
    }

    /** Yêu cầu GRN được quyết định theo từng dòng, vì mỗi nhóm hàng có thể áp chính sách khác nhau. */
    public AllocationPlan planAllocations(
            List<LineCandidateBundle> bundles,
            Predicate<InvoiceLineInfo> requireGrnForLine
    ) {
        if (bundles == null || bundles.isEmpty()) {
            return new AllocationPlan(List.of(), List.of());
        }

        // Sổ cái cục bộ theo PO line & GRN line để đảm bảo các dòng hóa đơn (n-1) không trừ trùng hạn mức
        Map<UUID, BigDecimal> poCapLedger = new HashMap<>();
        Map<UUID, BigDecimal> poEffectiveGrnLedger = new HashMap<>();
        Map<UUID, BigDecimal> grnLineLedger = new HashMap<>();

        for (LineCandidateBundle bundle : bundles) {
            for (PoLineCandidateResult c : bundle.candidates()) {
                poCapLedger.putIfAbsent(c.poLineId(), safeNonNegative(c.remainingCapacityQty()));
                poEffectiveGrnLedger.putIfAbsent(c.poLineId(), safeNonNegative(c.remainingGrnQty()));
                for (GrnLineAvailability g : c.availableGrnLines()) {
                    grnLineLedger.putIfAbsent(g.grnLineId(), safeNonNegative(g.remainingQty()));
                }
            }
        }

        List<PlannedPair> plannedPairs = new ArrayList<>();
        List<LineIssue> issues = new ArrayList<>();

        for (LineCandidateBundle bundle : bundles) {
            InvoiceLineInfo invLine = bundle.invoiceLine();
            BigDecimal requiredQty = safeNonNegative(invLine.unmatchedQty());
            if (requiredQty.signum() <= 0) {
                continue;
            }
            boolean requireGrn = requireGrnForLine.test(invLine);

            List<PoLineCandidateResult> candidates = bundle.candidates();
            if (candidates == null || candidates.isEmpty()) {
                issues.add(new LineIssue(
                        invLine,
                        LineIssueType.MISSING_PO,
                        null,
                        requiredQty,
                        ZERO_QTY,
                        String.format(
                                "Không tìm thấy đơn đặt hàng (PO) phù hợp cho dòng %d (mã hàng: %s)",
                                invLine.lineNo(), invLine.itemCode()
                        )
                ));
                continue;
            }

            PoLineCandidateResult top = candidates.get(0);

            // Kiểm tra tổng hạn mức PO còn lại TRƯỚC để phân biệt chính xác CAPACITY_EXCEEDED với MISSING_GRN
            BigDecimal totalPoCapacityLeft = candidates.stream()
                    .map(c -> poCapLedger.getOrDefault(c.poLineId(), ZERO_QTY))
                    .reduce(ZERO_QTY, BigDecimal::add);

            if (totalPoCapacityLeft.compareTo(requiredQty) < 0) {
                issues.add(new LineIssue(
                        invLine,
                        LineIssueType.CAPACITY_EXCEEDED,
                        top,
                        requiredQty,
                        totalPoCapacityLeft,
                        String.format(
                                "Dòng %d (%s) cần %s nhưng hạn mức PO khả dụng chỉ còn %s",
                                invLine.lineNo(), invLine.itemCode(),
                                requiredQty.toPlainString(), totalPoCapacityLeft.toPlainString()
                        )
                ));
                continue;
            }

            BigDecimal totalEffectiveGrnLeft = candidates.stream()
                    .map(c -> poEffectiveGrnLedger.getOrDefault(c.poLineId(), ZERO_QTY))
                    .reduce(ZERO_QTY, BigDecimal::add);

            // Đã nhập kho nhưng hóa đơn nhiều hơn -> lệch số lượng; chưa còn hàng nhập nào -> thiếu GRN
            if (requireGrn && totalEffectiveGrnLeft.signum() > 0
                    && totalEffectiveGrnLeft.compareTo(requiredQty) < 0) {
                issues.add(new LineIssue(
                        invLine,
                        LineIssueType.QTY_VARIANCE,
                        top,
                        requiredQty,
                        totalEffectiveGrnLeft,
                        String.format(
                                "Dòng %d (%s): số lượng hóa đơn %s vượt số lượng đã nhập kho chưa đối chiếu %s",
                                invLine.lineNo(), invLine.itemCode(),
                                requiredQty.toPlainString(), totalEffectiveGrnLeft.toPlainString()
                        )
                ));
                continue;
            }

            if (requireGrn && totalEffectiveGrnLeft.compareTo(requiredQty) < 0) {
                issues.add(new LineIssue(
                        invLine,
                        LineIssueType.MISSING_GRN,
                        top,
                        requiredQty,
                        totalEffectiveGrnLeft,
                        String.format(
                                "Dòng %d (%s) yêu cầu GRN với số lượng %s nhưng tồn GRN khả dụng chỉ còn %s",
                                invLine.lineNo(), invLine.itemCode(),
                                requiredQty.toPlainString(), totalEffectiveGrnLeft.toPlainString()
                        )
                ));
                continue;
            }

            BigDecimal remainingToAllocate = requiredQty;

            for (PoLineCandidateResult candidate : candidates) {
                if (remainingToAllocate.signum() <= 0) {
                    break;
                }

                UUID poLineId = candidate.poLineId();
                BigDecimal poCapLeft = poCapLedger.getOrDefault(poLineId, ZERO_QTY);
                if (poCapLeft.signum() <= 0) {
                    continue;
                }

                BigDecimal poGrnCapLeft = poEffectiveGrnLedger.getOrDefault(poLineId, ZERO_QTY);

                // Ưu tiên ghép theo từng GRN line theo thứ tự FIFO (giao hàng nhiều đợt)
                for (GrnLineAvailability grn : candidate.availableGrnLines()) {
                    if (remainingToAllocate.signum() <= 0 || poCapLeft.signum() <= 0 || poGrnCapLeft.signum() <= 0) {
                        break;
                    }
                    BigDecimal grnLeft = grnLineLedger.getOrDefault(grn.grnLineId(), ZERO_QTY);
                    if (grnLeft.signum() <= 0) {
                        continue;
                    }

                    BigDecimal take = remainingToAllocate.min(poCapLeft).min(poGrnCapLeft).min(grnLeft)
                            .setScale(QTY_SCALE, ROUNDING);
                    if (take.signum() <= 0) {
                        continue;
                    }

                    BigDecimal poAmount = take.multiply(candidate.unitPrice()).setScale(MONEY_SCALE, ROUNDING);
                    plannedPairs.add(new PlannedPair(
                            invLine, candidate, grn.grnLineId(), MatchType.THREE_WAY, take, poAmount
                    ));

                    remainingToAllocate = remainingToAllocate.subtract(take);
                    poCapLeft = poCapLeft.subtract(take);
                    poGrnCapLeft = poGrnCapLeft.subtract(take);
                    grnLineLedger.put(grn.grnLineId(), grnLeft.subtract(take));
                }

                // Chế độ 2-way (requireGrn = false): phân bổ phần còn lại không cần GRN
                if (!requireGrn && remainingToAllocate.signum() > 0 && poCapLeft.signum() > 0) {
                    BigDecimal take = remainingToAllocate.min(poCapLeft).setScale(QTY_SCALE, ROUNDING);
                    BigDecimal poAmount = take.multiply(candidate.unitPrice()).setScale(MONEY_SCALE, ROUNDING);
                    plannedPairs.add(new PlannedPair(
                            invLine, candidate, null, MatchType.TWO_WAY, take, poAmount
                    ));
                    remainingToAllocate = remainingToAllocate.subtract(take);
                    poCapLeft = poCapLeft.subtract(take);
                }

                poCapLedger.put(poLineId, poCapLeft);
                poEffectiveGrnLedger.put(poLineId, poGrnCapLeft);
            }

            // Phòng vệ: trường hợp 3-way nhưng GRN nằm trên ứng viên bị cắt bởi unlinkedConsumed hoặc cap khác
            if (remainingToAllocate.signum() > 0) {
                issues.add(new LineIssue(
                        invLine,
                        requireGrn ? LineIssueType.MISSING_GRN : LineIssueType.CAPACITY_EXCEEDED,
                        top,
                        requiredQty,
                        requiredQty.subtract(remainingToAllocate),
                        String.format(
                                "Không thể phân bổ đủ số lượng %s cho dòng %d (%s), còn thiếu %s",
                                requiredQty.toPlainString(), invLine.lineNo(),
                                invLine.itemCode(), remainingToAllocate.toPlainString()
                        )
                ));
            }
        }

        return new AllocationPlan(List.copyOf(plannedPairs), List.copyOf(issues));
    }

    private static BigDecimal safeNonNegative(BigDecimal value) {
        if (value == null || value.signum() <= 0) {
            return ZERO_QTY;
        }
        return value.setScale(QTY_SCALE, ROUNDING);
    }

    private static boolean sameItem(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return a.trim().equalsIgnoreCase(b.trim());
    }

    @SuppressWarnings("unused")
    private static BigDecimal dummyScaleGuard() {
        return HUNDRED.setScale(PCT_SCALE, RoundingMode.HALF_UP);
    }
}