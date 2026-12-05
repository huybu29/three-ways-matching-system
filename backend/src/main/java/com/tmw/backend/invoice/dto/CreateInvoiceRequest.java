package com.tmw.backend.invoice.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tmw.backend.common.enums.CurrencyCode;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateInvoiceRequest(
        @NotNull(message = "Nhà cung cấp (supplier_id) không được để trống")
        @JsonProperty("supplier_id")
        UUID supplierId,

        @JsonProperty("purchase_order_id")
        UUID purchaseOrderId,

        @NotBlank(message = "Ký hiệu hóa đơn (invoice_series) không được để trống")
        @Size(max = 50, message = "Ký hiệu hóa đơn tối đa 50 ký tự")
        @JsonProperty("invoice_series")
        String invoiceSeries,

        @NotBlank(message = "Số hóa đơn (invoice_number) không được để trống")
        @Size(max = 50, message = "Số hóa đơn tối đa 50 ký tự")
        @JsonProperty("invoice_number")
        String invoiceNumber,

        @NotNull(message = "Ngày hóa đơn (issue_date) không được để trống")
        @JsonProperty("issue_date")
        LocalDate issueDate,

        CurrencyCode currency,

        BigDecimal subtotal,

        @JsonProperty("vat_amount")
        BigDecimal vatAmount,

        BigDecimal total,

        @NotEmpty(message = "Hóa đơn phải có ít nhất 1 dòng hàng")
        @Valid
        List<InvoiceLineRequest> lines
) {
}