package com.tmw.backend.goodsreceipt.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tmw.backend.goodsreceipt.entity.GoodsReceipt;

public record GoodsReceiptResponse(
        UUID id,
        @JsonProperty("grn_number") String grnNumber,
        @JsonProperty("purchase_order_id") UUID purchaseOrderId,
        @JsonProperty("received_date") LocalDate receivedDate,
        String notes,
        @JsonProperty("created_by") UUID createdBy,
        Long version,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("updated_at") Instant updatedAt,
        List<GoodsReceiptLineResponse> lines
) {
    public static GoodsReceiptResponse from(GoodsReceipt grn) {
        List<GoodsReceiptLineResponse> lineResponses = grn.getLines().stream()
                .map(GoodsReceiptLineResponse::from)
                .toList();
        return new GoodsReceiptResponse(
                grn.getId(),
                grn.getGrnNumber(),
                grn.getPurchaseOrderId(),
                grn.getReceivedDate(),
                grn.getNotes(),
                grn.getCreatedBy(),
                grn.getVersion(),
                grn.getCreatedAt(),
                grn.getUpdatedAt(),
                lineResponses
        );
    }

    public static GoodsReceiptResponse summaryFrom(GoodsReceipt grn) {
        return new GoodsReceiptResponse(
                grn.getId(),
                grn.getGrnNumber(),
                grn.getPurchaseOrderId(),
                grn.getReceivedDate(),
                grn.getNotes(),
                grn.getCreatedBy(),
                grn.getVersion(),
                grn.getCreatedAt(),
                grn.getUpdatedAt(),
                null
        );
    }
}