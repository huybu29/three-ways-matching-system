package com.tmw.backend.report.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

public record VatInputReportResponse(
        String period,
        @JsonProperty("period_from") LocalDate periodFrom,
        @JsonProperty("period_to") LocalDate periodTo,
        @JsonProperty("total_before_tax") BigDecimal totalBeforeTax,
        @JsonProperty("total_vat") BigDecimal totalVat,
        @JsonProperty("invoice_count") int invoiceCount,
        List<VatRow> rows
) {
    public record VatRow(
            @JsonProperty("supplier_tax_code") String supplierTaxCode,
            @JsonProperty("supplier_name") String supplierName,
            @JsonProperty("invoice_series") String invoiceSeries,
            @JsonProperty("invoice_number") String invoiceNumber,
            @JsonProperty("issue_date") LocalDate issueDate,
            @JsonProperty("subtotal_before_tax") BigDecimal subtotalBeforeTax,
            @JsonProperty("vat_rate") BigDecimal vatRate,
            @JsonProperty("vat_amount") BigDecimal vatAmount
    ) {}
}