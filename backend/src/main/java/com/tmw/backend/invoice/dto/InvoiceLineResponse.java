package com.tmw.backend.invoice.dto;

import java.math.BigDecimal;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tmw.backend.invoice.entity.InvoiceLine;

public record InvoiceLineResponse(
        UUID id,
        @JsonProperty("po_line_id") UUID poLineId,
        @JsonProperty("line_no") Integer lineNo,
        @JsonProperty("item_code") String itemCode,
        String description,
        BigDecimal qty,
        @JsonProperty("matched_qty") BigDecimal matchedQty,
        @JsonProperty("unit_price") BigDecimal unitPrice,
        @JsonProperty("vat_rate") BigDecimal vatRate,
        @JsonProperty("line_amount") BigDecimal lineAmount,
        @JsonProperty("vat_amount") BigDecimal vatAmount
) {
    public static InvoiceLineResponse from(InvoiceLine line) {
        return new InvoiceLineResponse(
                line.getId(),
                line.getPoLineId(),
                line.getLineNo(),
                line.getItemCode(),
                line.getDescription(),
                line.getQty(),
                line.getMatchedQty(),
                line.getUnitPrice(),
                line.getVatRate(),
                line.getLineAmount(),
                line.getVatAmount()
        );
    }
}