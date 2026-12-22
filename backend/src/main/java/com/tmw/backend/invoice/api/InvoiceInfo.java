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
        BigDecimal total,
        String supplierTaxCode
) {
    public InvoiceInfo(
            UUID id,
            UUID supplierId,
            String invoiceSeries,
            String invoiceNumber,
            InvoiceStatus status,
            UUID createdBy
    ) {
        this(id, supplierId, invoiceSeries, invoiceNumber, status, createdBy, null, null, null, null);
    }

    public InvoiceInfo(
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
        this(id, supplierId, invoiceSeries, invoiceNumber, status, createdBy, currency, vatAmount, total, null);
    }
}