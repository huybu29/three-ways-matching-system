package com.tmw.backend.invoice.api;

import java.math.BigDecimal;
import java.util.UUID;

public record InvoiceLineAllocationRequest(
        UUID invoiceLineId,
        BigDecimal qty
) {
}