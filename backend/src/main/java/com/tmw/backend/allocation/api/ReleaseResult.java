package com.tmw.backend.allocation.api;

import java.math.BigDecimal;
import java.util.UUID;

public record ReleaseResult(
        UUID matchLineId,
        UUID poLineId,
        ReleaseStatus status,
        String previousAllocationState,
        BigDecimal releasedQty,
        BigDecimal releasedAmount,
        CapacitySnapshot currentCapacity
) {
    public boolean released() {
        return status == ReleaseStatus.RELEASED;
    }

    public static ReleaseResult released(
            UUID matchLineId,
            UUID poLineId,
            String previousAllocationState,
            BigDecimal releasedQty,
            BigDecimal releasedAmount,
            CapacitySnapshot updatedCapacity
    ) {
        return new ReleaseResult(
                matchLineId,
                poLineId,
                ReleaseStatus.RELEASED,
                previousAllocationState,
                releasedQty,
                releasedAmount,
                updatedCapacity
        );
    }

    public static ReleaseResult skipped(
            UUID matchLineId,
            UUID poLineId,
            String currentAllocationState,
            CapacitySnapshot currentCapacity
    ) {
        return new ReleaseResult(
                matchLineId,
                poLineId,
                ReleaseStatus.SKIPPED_NOT_RESERVED,
                currentAllocationState,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                currentCapacity
        );
    }

    public static ReleaseResult notFound(UUID matchLineId) {
        return new ReleaseResult(
                matchLineId,
                null,
                ReleaseStatus.NOT_FOUND,
                null,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                null
        );
    }
}