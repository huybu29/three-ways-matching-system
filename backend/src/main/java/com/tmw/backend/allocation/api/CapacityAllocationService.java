package com.tmw.backend.allocation.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.Map;
public interface CapacityAllocationService {

    CapacitySnapshot reserve(UUID poLineId, BigDecimal qty, BigDecimal amount);

    CapacitySnapshot reserve(UUID poLineId, BigDecimal qty, BigDecimal amount, boolean requireGrn);

    CapacitySnapshot confirm(UUID poLineId, BigDecimal qty, BigDecimal amount);

    CapacitySnapshot release(UUID poLineId, BigDecimal qty, BigDecimal amount);

    CapacitySnapshot addReceived(UUID poLineId, BigDecimal qty, BigDecimal amount);

    CapacitySnapshot getSnapshot(UUID poLineId);
    Map<UUID, CapacitySnapshot> getSnapshots(List<UUID> poLineIds);
    List<CapacitySnapshot> reserveBatch(List<AllocationLineRequest> items);
}