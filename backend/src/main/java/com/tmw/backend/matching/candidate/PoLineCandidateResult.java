package com.tmw.backend.matching.candidate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.tmw.backend.matching.scoring.ConfidenceBreakdown;
import com.tmw.backend.matching.strategy.MatchingContext;
import com.tmw.backend.purchaseorder.PoStatus;

public record PoLineCandidateResult(
        UUID poId,
        String poNumber,
        LocalDate orderDate,
        PoStatus poStatus,
        UUID supplierId,
        UUID poLineId,
        int lineNo,
        String itemCode,
        String itemCategory,
        String description,
        BigDecimal orderedQty,
        BigDecimal unitPrice,
        BigDecimal remainingCapacityQty,
        BigDecimal remainingCapacityAmount,
        BigDecimal totalReceivedGrnQty,
        BigDecimal remainingGrnQty,
        List<GrnLineAvailability> availableGrnLines,
        ConfidenceBreakdown confidence
) {
    public MatchingContext.PoLineCandidate toContextCandidate() {
        UUID firstAvailableGrnLineId = availableGrnLines.stream()
                .filter(g -> g.remainingQty().signum() > 0)
                .map(GrnLineAvailability::grnLineId)
                .findFirst()
                .orElse(null);

        return new MatchingContext.PoLineCandidate(
                poId,
                poLineId,
                supplierId,
                itemCode,
                unitPrice,
                remainingCapacityQty,
                remainingGrnQty,
                firstAvailableGrnLineId
        );
    }
}