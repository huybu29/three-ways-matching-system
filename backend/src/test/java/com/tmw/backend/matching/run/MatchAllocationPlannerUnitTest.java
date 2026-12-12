package com.tmw.backend.matching.run;

import com.tmw.backend.matching.api.MatchType;
import com.tmw.backend.matching.candidate.GrnLineAvailability;
import com.tmw.backend.matching.candidate.PoLineCandidateResult;
import com.tmw.backend.matching.run.MatchAllocationPlanner.LineToPlan;
import com.tmw.backend.matching.run.MatchAllocationPlanner.Plan;
import com.tmw.backend.matching.run.MatchAllocationPlanner.PlannedAllocation;
import com.tmw.backend.matching.run.MatchAllocationPlanner.ShortageReason;
import com.tmw.backend.matching.scoring.ConfidenceBreakdown;
import com.tmw.backend.purchaseorder.PoStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class MatchAllocationPlannerUnitTest {

    // ------------------------------------------------------------------ khớp hoàn hảo

    @Test
    void perfectThreeWayMatchUsesSingleGrnLine() {
        Grn g1 = grn("2026-03-05", "100");
        PoLineCandidateResult po = candidate("PO-1", "2026-03-01", "100", g1);

        Plan plan = MatchAllocationPlanner.plan(List.of(line(1, "100", po)), true);

        assertThat(plan.shortages()).isEmpty();
        assertThat(plan.allocations()).hasSize(1);
        PlannedAllocation a = plan.allocations().get(0);
        assertThat(a.matchType()).isEqualTo(MatchType.THREE_WAY);
        assertThat(a.grnLineId()).isEqualTo(g1.id);
        assertThat(a.qty()).isEqualByComparingTo("100");
    }

    // ------------------------------------------------------------------ giao nhiều đợt (FIFO GRN)

    @Test
    void partialDeliveriesAreConsumedOldestGrnFirstAndSplitTheInvoiceLine() {
        Grn older = grn("2026-03-05", "40");
        Grn newer = grn("2026-03-20", "30");
        PoLineCandidateResult po = candidate("PO-1", "2026-03-01", "100", older, newer);

        Plan plan = MatchAllocationPlanner.plan(List.of(line(1, "50", po)), true);

        assertThat(plan.shortages()).isEmpty();
        assertThat(plan.allocations()).hasSize(2);
        assertThat(plan.allocations().get(0).grnLineId()).isEqualTo(older.id);
        assertThat(plan.allocations().get(0).qty()).isEqualByComparingTo("40");
        assertThat(plan.allocations().get(1).grnLineId()).isEqualTo(newer.id);
        assertThat(plan.allocations().get(1).qty()).isEqualByComparingTo("10");
    }

    // ------------------------------------------------------------------ một-nhiều qua nhiều PO

    @Test
    void oneInvoiceLineSpansTwoPurchaseOrdersInRankOrder() {
        PoLineCandidateResult poA = candidate("PO-A", "2026-03-01", "80", grn("2026-03-02", "80"));
        PoLineCandidateResult poB = candidate("PO-B", "2026-03-15", "100", grn("2026-03-16", "100"));

        Plan plan = MatchAllocationPlanner.plan(List.of(line(1, "120", poA, poB)), true);

        assertThat(plan.shortages()).isEmpty();
        assertThat(plan.allocations()).extracting(a -> a.candidate().poNumber()).containsExactly("PO-A", "PO-B");
        assertThat(plan.allocations().get(0).qty()).isEqualByComparingTo("80");
        assertThat(plan.allocations().get(1).qty()).isEqualByComparingTo("40");
    }

    // ------------------------------------------------------------------ nhiều-một (sổ tạm)

    @Test
    void severalInvoiceLinesShareOnePoLineWithoutExceedingIt() {
        PoLineCandidateResult shared = candidate("PO-1", "2026-03-01", "60", grn("2026-03-02", "60"));

        Plan plan = MatchAllocationPlanner.plan(List.of(line(1, "30", shared), line(2, "50", shared)), true);

        BigDecimal total = plan.allocations().stream().map(PlannedAllocation::qty).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(total).isEqualByComparingTo("60");
        assertThat(plan.shortages()).hasSize(1);
        assertThat(plan.shortages().get(0).invoiceLineNo()).isEqualTo(2);
        assertThat(plan.shortages().get(0).missingQty()).isEqualByComparingTo("20");
        assertThat(plan.shortages().get(0).reason()).isEqualTo(ShortageReason.PO_CAPACITY);
    }

    @Test
    void lineWithFewerCandidatesIsPlannedFirst() {
        PoLineCandidateResult scarce = candidate("PO-1", "2026-03-01", "50", grn("2026-03-02", "50"));
        PoLineCandidateResult other = candidate("PO-2", "2026-03-03", "50", grn("2026-03-04", "50"));

        // Dòng 1 có 2 ứng viên (scarce xếp đầu), dòng 2 chỉ có scarce → dòng 2 phải được xét trước
        Plan plan = MatchAllocationPlanner.plan(List.of(line(1, "50", scarce, other), line(2, "50", scarce)), true);

        assertThat(plan.shortages()).isEmpty();
        assertThat(plan.allocations()).anyMatch(a -> a.invoiceLineNo() == 2 && a.candidate().poNumber().equals("PO-1"));
        assertThat(plan.allocations()).anyMatch(a -> a.invoiceLineNo() == 1 && a.candidate().poNumber().equals("PO-2"));
    }

    // ------------------------------------------------------------------ thiếu GRN / vượt hạn mức / không có PO

    @Test
    void missingGrnWhenPoHasCapacityButGoodsNotReceived() {
        PoLineCandidateResult notReceived = candidate("PO-1", "2026-03-01", "100");

        Plan plan = MatchAllocationPlanner.plan(List.of(line(1, "10", notReceived)), true);

        assertThat(plan.allocations()).isEmpty();
        assertThat(plan.shortages()).hasSize(1);
        assertThat(plan.shortages().get(0).reason()).isEqualTo(ShortageReason.MISSING_GRN);
        assertThat(plan.shortages().get(0).missingQty()).isEqualByComparingTo("10");
    }

    @Test
    void partiallyReceivedGivesPartialMatchPlusMissingGrnForTheRest() {
        PoLineCandidateResult po = candidate("PO-1", "2026-03-01", "100", grn("2026-03-02", "6"));

        Plan plan = MatchAllocationPlanner.plan(List.of(line(1, "10", po)), true);

        assertThat(plan.allocations()).hasSize(1);
        assertThat(plan.allocations().get(0).qty()).isEqualByComparingTo("6");
        assertThat(plan.shortages().get(0).reason()).isEqualTo(ShortageReason.MISSING_GRN);
        assertThat(plan.shortages().get(0).missingQty()).isEqualByComparingTo("4");
    }

    @Test
    void capacityExceededWhenPoRemainingTooSmall() {
        PoLineCandidateResult po = candidate("PO-1", "2026-03-01", "3", grn("2026-03-02", "50"));

        Plan plan = MatchAllocationPlanner.plan(List.of(line(1, "10", po)), true);

        assertThat(plan.allocations().get(0).qty()).isEqualByComparingTo("3");
        assertThat(plan.shortages().get(0).reason()).isEqualTo(ShortageReason.PO_CAPACITY);
        assertThat(plan.shortages().get(0).missingQty()).isEqualByComparingTo("7");
    }

    @Test
    void noCandidateGivesNoCandidateShortage() {
        Plan plan = MatchAllocationPlanner.plan(List.of(line(1, "5")), true);

        assertThat(plan.allocations()).isEmpty();
        assertThat(plan.shortages().get(0).reason()).isEqualTo(ShortageReason.NO_CANDIDATE);
    }

    // ------------------------------------------------------------------ 2 chiều

    @Test
    void twoWayIgnoresGrnAndUsesPoRemaining() {
        PoLineCandidateResult notReceived = candidate("PO-1", "2026-03-01", "100");

        Plan plan = MatchAllocationPlanner.plan(List.of(line(1, "10", notReceived)), false);

        assertThat(plan.shortages()).isEmpty();
        assertThat(plan.allocations()).hasSize(1);
        assertThat(plan.allocations().get(0).matchType()).isEqualTo(MatchType.TWO_WAY);
        assertThat(plan.allocations().get(0).grnLineId()).isNull();
        assertThat(plan.allocations().get(0).referenceQty()).isEqualByComparingTo("100");
    }

    @Test
    void linesWithNothingToMatchAreSkipped() {
        PoLineCandidateResult po = candidate("PO-1", "2026-03-01", "100", grn("2026-03-02", "100"));

        Plan plan = MatchAllocationPlanner.plan(List.of(line(1, "0", po)), true);

        assertThat(plan.allocations()).isEmpty();
        assertThat(plan.shortages()).isEmpty();
    }

    // ------------------------------------------------------------------ helpers

    private static final UUID SUPPLIER = UUID.randomUUID();

    private record Grn(UUID id, LocalDate date, BigDecimal remaining) {
    }

    private static Grn grn(String date, String remaining) {
        return new Grn(UUID.randomUUID(), LocalDate.parse(date), new BigDecimal(remaining));
    }

    private static PoLineCandidateResult candidate(String poNumber, String orderDate, String remaining, Grn... grns) {
        List<GrnLineAvailability> available = new ArrayList<>();
        BigDecimal totalGrn = BigDecimal.ZERO;
        for (Grn g : grns) {
            available.add(new GrnLineAvailability(UUID.randomUUID(), "GRN-" + g.date, g.id, g.date, g.remaining,
                    BigDecimal.ZERO, g.remaining));
            totalGrn = totalGrn.add(g.remaining);
        }
        BigDecimal one = BigDecimal.ONE;
        return new PoLineCandidateResult(UUID.nameUUIDFromBytes(poNumber.getBytes()), poNumber, LocalDate.parse(orderDate),
                PoStatus.OPEN, SUPPLIER, UUID.randomUUID(), 1, "ITEM-A", null, new BigDecimal("1000"),
                new BigDecimal("100"), new BigDecimal(remaining), new BigDecimal(remaining).multiply(new BigDecimal("100")),
                totalGrn, totalGrn, available, new ConfidenceBreakdown(one, one, one, one, one, one));
    }

    private static LineToPlan line(int lineNo, String need, PoLineCandidateResult... candidates) {
        return new LineToPlan(UUID.randomUUID(), lineNo, new BigDecimal(need), new BigDecimal("100"), List.of(candidates));
    }
}
