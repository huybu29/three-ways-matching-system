package com.tmw.backend.invoice.api;

import java.math.BigDecimal;
import java.util.UUID;

public record InvoiceLineInfo(
        UUID id,
        Integer lineNo,
        String itemCode,
        BigDecimal unitPrice,
        BigDecimal unmatchedQty,
        BigDecimal vatRate
) {
    public InvoiceLineInfo(
            UUID id,
            Integer lineNo,
            String itemCode,
            BigDecimal unitPrice,
            BigDecimal unmatchedQty
    ) {
        this(id, lineNo, itemCode, unitPrice, unmatchedQty, null);
    }
}