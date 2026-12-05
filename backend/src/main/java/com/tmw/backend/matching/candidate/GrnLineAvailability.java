package com.tmw.backend.matching.candidate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record GrnLineAvailability(
        UUID grnId,
        String grnNumber,
        UUID grnLineId,
        LocalDate receivedDate,
        BigDecimal receivedQty,
        BigDecimal consumedQty,
        BigDecimal remainingQty
) {
}