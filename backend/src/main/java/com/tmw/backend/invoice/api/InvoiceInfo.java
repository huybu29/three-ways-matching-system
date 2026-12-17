package com.tmw.backend.invoice.api;

import java.math.BigDecimal;
import java.util.UUID;

import com.tmw.backend.common.enums.CurrencyCode;

public record InvoiceInfo(
        UUID id,
        UUID supplierId,
        String invoiceSeries,
        String invoiceNumber,
        InvoiceStatus status,
        UUID createdBy,
        CurrencyCode currency,
        BigDecimal vatAmount,
        BigDecimal total
) {
    public InvoiceInfo(
            UUID id,
            UUID supplierId,
            String invoiceSeries,
            String invoiceNumber,
            InvoiceStatus status,
            UUID createdBy
    ) {
        this(id, supplierId, invoiceSeries, invoiceNumber, status, createdBy, null, null, null);
    }
}