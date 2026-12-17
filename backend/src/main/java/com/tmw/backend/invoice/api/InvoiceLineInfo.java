package com.tmw.backend.invoice.api;

import java.math.BigDecimal;
import java.util.UUID;

public record InvoiceLineInfo(
        UUID id,
        Integer lineNo,
        String itemCode,
        BigDecimal unitPrice,
        BigDecimal unmatchedQty
) {
}