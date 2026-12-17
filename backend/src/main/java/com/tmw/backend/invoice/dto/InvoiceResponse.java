package com.tmw.backend.invoice.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.invoice.entity.Invoice;

public record InvoiceResponse(
        UUID id,
        @JsonProperty("supplier_id") UUID supplierId,
        @JsonProperty("purchase_order_id") UUID purchaseOrderId,
        @JsonProperty("invoice_series") String invoiceSeries,
        @JsonProperty("invoice_number") String invoiceNumber,
        @JsonProperty("issue_date") LocalDate issueDate,
        CurrencyCode currency,
        InvoiceStatus status,
        BigDecimal subtotal,
        @JsonProperty("vat_amount") BigDecimal vatAmount,
        BigDecimal total,
        @JsonProperty("created_by") UUID createdBy,
        @JsonProperty("approved_by") UUID approvedBy,
        @JsonProperty("posted_by") UUID postedBy,
        @JsonProperty("status_reason") String statusReason,
        Long version,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("updated_at") Instant updatedAt,
        List<InvoiceLineResponse> lines
) {
    public static InvoiceResponse from(Invoice invoice) {
        List<InvoiceLineResponse> lineResponses = invoice.getLines().stream()
                .map(InvoiceLineResponse::from)
                .toList();
        return new InvoiceResponse(
                invoice.getId(),
                invoice.getSupplierId(),
                invoice.getPurchaseOrderId(),
                invoice.getInvoiceSeries(),
                invoice.getInvoiceNumber(),
                invoice.getIssueDate(),
                invoice.getCurrency(),
                invoice.getStatus(),
                invoice.getSubtotal(),
                invoice.getVatAmount(),
                invoice.getTotal(),
                invoice.getCreatedBy(),
                invoice.getApprovedBy(),
                invoice.getPostedBy(),
                invoice.getStatusReason(),
                invoice.getVersion(),
                invoice.getCreatedAt(),
                invoice.getUpdatedAt(),
                lineResponses
        );
    }

    public static InvoiceResponse summaryFrom(Invoice invoice) {
        return new InvoiceResponse(
                invoice.getId(),
                invoice.getSupplierId(),
                invoice.getPurchaseOrderId(),
                invoice.getInvoiceSeries(),
                invoice.getInvoiceNumber(),
                invoice.getIssueDate(),
                invoice.getCurrency(),
                invoice.getStatus(),
                invoice.getSubtotal(),
                invoice.getVatAmount(),
                invoice.getTotal(),
                invoice.getCreatedBy(),
                invoice.getApprovedBy(),
                invoice.getPostedBy(),
                invoice.getStatusReason(),
                invoice.getVersion(),
                invoice.getCreatedAt(),
                invoice.getUpdatedAt(),
                null
        );
    }
}