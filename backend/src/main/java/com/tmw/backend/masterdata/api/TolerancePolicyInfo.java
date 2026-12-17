package com.tmw.backend.masterdata.api;

import java.math.BigDecimal;
import java.util.UUID;

public record TolerancePolicyInfo(
        UUID id,
        boolean requireGrn,
        BigDecimal qtyTolerancePct,
        BigDecimal priceTolerancePct,
        BigDecimal amountToleranceAbs
) {
}