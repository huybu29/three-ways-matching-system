package com.tmw.backend.matching.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MatchLineAllocationGateway {

    Optional<MatchLineAllocationRecord> lockByIdForUpdate(UUID matchLineId);

    int markReleasedIfReserved(UUID matchLineId);
    List<MatchLineAllocationRecord> findByMatchIdOrderedByPoLine(UUID matchId);

    int markAllocatedIfReserved(UUID matchLineId);    

    List<PoLineMatchLineTotals> aggregateActiveTotalsByPoLine();

    record MatchLineAllocationRecord(
            UUID matchLineId,
            UUID poLineId,
            BigDecimal qty,
            BigDecimal amount,
            String allocationState
    ) {
    }

    record PoLineMatchLineTotals(
            UUID poLineId,
            BigDecimal reservedQty,
            BigDecimal reservedAmount,
            BigDecimal allocatedQty,
            BigDecimal allocatedAmount
    ) {
    }
}