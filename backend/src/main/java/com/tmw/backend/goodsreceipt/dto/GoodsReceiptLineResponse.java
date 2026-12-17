package com.tmw.backend.goodsreceipt.dto;

import java.math.BigDecimal;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tmw.backend.goodsreceipt.entity.GoodsReceiptLine;

public record GoodsReceiptLineResponse(
        UUID id,
        @JsonProperty("po_line_id") UUID poLineId,
        @JsonProperty("received_qty") BigDecimal receivedQty,
        String notes
) {
    public static GoodsReceiptLineResponse from(GoodsReceiptLine line) {
        return new GoodsReceiptLineResponse(
                line.getId(),
                line.getPoLineId(),
                line.getReceivedQty(),
                line.getNotes()
        );
    }
}