package com.tmw.backend.invoice.api;

import java.math.BigDecimal;
import java.util.UUID;

public record InvoiceLineSnapshot(
        UUID invoiceLineId,
        Integer lineNo,
        String itemCode,
        BigDecimal qty,
        BigDecimal matchedQty,
        BigDecimal unmatchedQty
) {
}