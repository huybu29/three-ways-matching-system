package com.tmw.backend.allocation.api;

import java.util.List;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;

public record BatchReservationResult(List<LineReservationResult> results) {

    public BatchReservationResult {
        results = (results == null) ? List.of() : List.copyOf(results);
    }

    public boolean allSucceeded() {
        return results.stream().allMatch(LineReservationResult::reserved);
    }

    public int reservedCount() {
        return (int) results.stream().filter(LineReservationResult::reserved).count();
    }

    public int failedCount() {
        return results.size() - reservedCount();
    }

    public List<LineReservationResult> failures() {
        return results.stream().filter(r -> !r.reserved()).toList();
    }

    public List<CapacitySnapshot> snapshots() {
        return results.stream().map(LineReservationResult::currentCapacity).toList();
    }


    public void throwIfAnyFailed() {
        for (LineReservationResult item : results) {
            if (item.status() == ReservationStatus.NOT_FOUND) {
                throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, item.reason());
            }
            if (item.status() == ReservationStatus.CAPACITY_EXCEEDED) {
                throw new AllocationCapacityExceededException(
                        item.currentCapacity(),
                        item.requestedQty(),
                        item.requestedAmount()
                );
            }
        }
    }
}