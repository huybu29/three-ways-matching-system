package com.tmw.backend.goodsreceipt.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record GoodsReceiptCreatedEvent(
        UUID goodsReceiptId,
        UUID purchaseOrderId,
        List<UUID> poLineIds,
        Instant receivedAt
) {
}