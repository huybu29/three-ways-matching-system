package com.tmw.backend.matching.run;

import com.tmw.backend.matching.api.MatchType;
import com.tmw.backend.matching.candidate.GrnLineAvailability;
import com.tmw.backend.matching.candidate.PoLineCandidateResult;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Bộ phân bổ của match-runs (logic thuần, không truy cập DB) theo docs/design/be5-one-to-many-allocation-design.md.
 *
 * <ul>
 *   <li>Dòng hóa đơn ít ứng viên nhất được xét trước (khó ghép nhất), rồi theo line_no.</li>
 *   <li>Mỗi dòng duyệt ứng viên theo thứ hạng của CandidateFinder (điểm cao trước).</li>
 *   <li>Sổ tạm theo dòng PO và dòng GRN: nhiều dòng hóa đơn cùng trỏ một dòng PO (nhiều-một) không lấy quá tổng.</li>
 *   <li>Một dòng hóa đơn trải qua nhiều dòng PO / nhiều GRN là một-nhiều (tách dòng).</li>
 *   <li>3 chiều: trong một dòng PO, lấy GRN cũ trước (FIFO theo ngày nhận – thứ tự CandidateFinder trả về).</li>
 *   <li>Phần thiếu được phân loại: NO_CANDIDATE / MISSING_GRN / PO_CAPACITY để tạo ngoại lệ tương ứng.</li>
 * </ul>
 * Số dư trong sổ tạm chỉ để lập kế hoạch; giữ chỗ thật vẫn do CapacityReservationApi quyết định.
 */
public final class MatchAllocationPlanner {

    private static final int SCALE = 4;

    private MatchAllocationPlanner() {
    }

    /** Một dòng hóa đơn cần ghép cùng danh sách ứng viên đã xếp hạng. */
    public record LineToPlan(
            UUID invoiceLineId,
            int lineNo,
            BigDecimal needQty,
            BigDecimal invoiceUnitPrice,
            List<PoLineCandidateResult> rankedCandidates
    ) {
        public LineToPlan {
            rankedCandidates = rankedCandidates == null ? List.of() : List.copyOf(rankedCandidates);
        }
    }

    /**
     * Một phần ghép dự kiến.
     *
     * @param referenceQty số lượng tham chiếu khả dụng trên GRN (3 chiều) hoặc PO (2 chiều) lúc lấy
     */
    public record PlannedAllocation(
            UUID invoiceLineId,
            int invoiceLineNo,
            PoLineCandidateResult candidate,
            UUID grnLineId,
            MatchType matchType,
            BigDecimal qty,
            BigDecimal referenceQty,
            BigDecimal invoiceUnitPrice
    ) {
    }

    public enum ShortageReason {
        /** Không có dòng PO ứng viên nào. */
        NO_CANDIDATE,
        /** Còn hạn mức PO nhưng chưa nhận đủ hàng (require_grn). */
        MISSING_GRN,
        /** Hết hạn mức PO. */
        PO_CAPACITY
    }

    public record Shortage(UUID invoiceLineId, int invoiceLineNo, BigDecimal missingQty, ShortageReason reason) {
    }

    public record Plan(List<PlannedAllocation> allocations, List<Shortage> shortages) {
        public Plan {
            allocations = List.copyOf(allocations);
            shortages = List.copyOf(shortages);
        }
    }

    public static Plan plan(List<LineToPlan> lines, boolean requireGrn) {
        Map<UUID, BigDecimal> poLedger = new HashMap<>();
        Map<UUID, BigDecimal> grnLedger = new HashMap<>();
        for (LineToPlan line : lines) {
            for (PoLineCandidateResult c : line.rankedCandidates()) {
                poLedger.putIfAbsent(c.poLineId(), nonNegative(c.remainingCapacityQty()));
                for (GrnLineAvailability g : c.availableGrnLines()) {
                    grnLedger.putIfAbsent(g.grnLineId(), nonNegative(g.remainingQty()));
                }
            }
        }

        List<LineToPlan> ordered = lines.stream()
                .filter(l -> l.needQty() != null && l.needQty().signum() > 0)
                .sorted(Comparator.comparingInt((LineToPlan l) -> l.rankedCandidates().size())
                        .thenComparingInt(LineToPlan::lineNo))
                .toList();

        List<PlannedAllocation> allocations = new ArrayList<>();
        List<Shortage> shortages = new ArrayList<>();

        for (LineToPlan line : ordered) {
            BigDecimal need = scale(line.needQty());
            for (PoLineCandidateResult candidate : line.rankedCandidates()) {
                if (need.signum() == 0) {
                    break;
                }
                BigDecimal poAvailable = poLedger.get(candidate.poLineId());
                if (poAvailable.signum() <= 0) {
                    continue;
                }
                if (requireGrn) {
                    for (GrnLineAvailability grn : candidate.availableGrnLines()) {
                        if (need.signum() == 0 || poAvailable.signum() <= 0) {
                            break;
                        }
                        BigDecimal grnAvailable = grnLedger.get(grn.grnLineId());
                        BigDecimal take = need.min(poAvailable).min(grnAvailable);
                        if (take.signum() <= 0) {
                            continue;
                        }
                        allocations.add(new PlannedAllocation(line.invoiceLineId(), line.lineNo(), candidate,
                                grn.grnLineId(), MatchType.THREE_WAY, take, grnAvailable, line.invoiceUnitPrice()));
                        grnLedger.put(grn.grnLineId(), grnAvailable.subtract(take));
                        poAvailable = poAvailable.subtract(take);
                        need = need.subtract(take);
                    }
                } else {
                    BigDecimal take = need.min(poAvailable);
                    allocations.add(new PlannedAllocation(line.invoiceLineId(), line.lineNo(), candidate,
                            null, MatchType.TWO_WAY, take, poAvailable, line.invoiceUnitPrice()));
                    poAvailable = poAvailable.subtract(take);
                    need = need.subtract(take);
                }
                poLedger.put(candidate.poLineId(), poAvailable);
            }

            if (need.signum() > 0) {
                shortages.add(new Shortage(line.invoiceLineId(), line.lineNo(), need, shortageReason(line, requireGrn, poLedger)));
            }
        }
        return new Plan(allocations, shortages);
    }

    private static ShortageReason shortageReason(LineToPlan line, boolean requireGrn, Map<UUID, BigDecimal> poLedger) {
        if (line.rankedCandidates().isEmpty()) {
            return ShortageReason.NO_CANDIDATE;
        }
        if (requireGrn) {
            Set<UUID> poLines = new LinkedHashSet<>();
            line.rankedCandidates().forEach(c -> poLines.add(c.poLineId()));
            boolean poCapacityLeft = poLines.stream().anyMatch(id -> poLedger.get(id).signum() > 0);
            if (poCapacityLeft) {
                return ShortageReason.MISSING_GRN;
            }
        }
        return ShortageReason.PO_CAPACITY;
    }

    private static BigDecimal nonNegative(BigDecimal v) {
        if (v == null || v.signum() < 0) {
            return BigDecimal.ZERO.setScale(SCALE);
        }
        return scale(v);
    }

    private static BigDecimal scale(BigDecimal v) {
        return v.setScale(SCALE, RoundingMode.HALF_UP);
    }
}
