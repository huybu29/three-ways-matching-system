package com.tmw.backend.allocation.api;

import java.math.BigDecimal;
import java.util.UUID;

public record CapacityDrift(
        UUID poLineId,
        BigDecimal capacityReservedQty,
        BigDecimal matchLineReservedQty,
        BigDecimal capacityReservedAmount,
        BigDecimal matchLineReservedAmount,
        BigDecimal capacityAllocatedQty,
        BigDecimal matchLineAllocatedQty,
        BigDecimal capacityAllocatedAmount,
        BigDecimal matchLineAllocatedAmount,
        boolean invariantViolated,
        String summary
) {
}