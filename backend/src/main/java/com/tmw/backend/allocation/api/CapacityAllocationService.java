package com.tmw.backend.allocation.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface CapacityAllocationService {

    CapacitySnapshot reserve(UUID poLineId, BigDecimal qty, BigDecimal amount);

    CapacitySnapshot reserve(UUID poLineId, BigDecimal qty, BigDecimal amount, boolean requireGrn);

  
    BatchReservationResult reserveBatch(List<AllocationLineRequest> items);

    default List<CapacitySnapshot> reserveBatchStrict(List<AllocationLineRequest> items) {
        BatchReservationResult result = reserveBatch(items);
        result.throwIfAnyFailed();
        return result.snapshots();
    }

    CapacitySnapshot confirm(UUID poLineId, BigDecimal qty, BigDecimal amount);

  
    ReleaseResult releaseForMatchLine(UUID matchLineId);

  
    @Deprecated(forRemoval = false)
    CapacitySnapshot release(UUID poLineId, BigDecimal qty, BigDecimal amount);

    CapacitySnapshot addReceived(UUID poLineId, BigDecimal qty, BigDecimal amount);

    CapacitySnapshot getSnapshot(UUID poLineId);

    Map<UUID, CapacitySnapshot> getSnapshots(List<UUID> poLineIds);
    List<CapacitySnapshot> commitAllocation(UUID matchLineIds);


    List<ReleaseResult> releaseAll(UUID matchLineIds);
}