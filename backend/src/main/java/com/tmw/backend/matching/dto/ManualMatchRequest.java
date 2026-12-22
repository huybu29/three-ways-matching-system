package com.tmw.backend.matching.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

public record ManualMatchRequest(
        @NotNull(message = "Hóa đơn (invoice_id) không được để trống")
        @JsonProperty("invoice_id")
        UUID invoiceId,

        @NotEmpty(message = "Danh sách phân bổ (allocations) phải có ít nhất 1 dòng")
        List<@Valid ManualAllocationLineRequest> allocations,

        @JsonProperty("require_grn")
        Boolean requireGrn,

        @JsonProperty("supplier_tax_code")
        String supplierTaxCode
) {
    public ManualMatchRequest(
            UUID invoiceId,
            List<ManualAllocationLineRequest> allocations,
            Boolean requireGrn
    ) {
        this(invoiceId, allocations, requireGrn, null);
    }

    public record ManualAllocationLineRequest(
            @NotNull(message = "Dòng hóa đơn (invoice_line_id) không được để trống")
            @JsonProperty("invoice_line_id")
            UUID invoiceLineId,

            @NotNull(message = "Dòng PO (po_line_id) không được để trống")
            @JsonProperty("po_line_id")
            UUID poLineId,

            @JsonProperty("grn_line_id")
            UUID grnLineId,

            @NotNull(message = "Số lượng phân bổ (qty) không được để trống")
            @DecimalMin(value = "0.0001", message = "Số lượng phân bổ (qty) phải lớn hơn 0")
            BigDecimal qty,

            @DecimalMin(value = "0.0000", message = "Giá trị phân bổ (amount) không được âm")
            BigDecimal amount
    ) {
    }
}