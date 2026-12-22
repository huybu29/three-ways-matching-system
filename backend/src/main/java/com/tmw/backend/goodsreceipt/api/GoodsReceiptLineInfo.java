package com.tmw.backend.goodsreceipt.api;

import java.math.BigDecimal;
import java.util.UUID;

public record GoodsReceiptLineInfo(
        UUID id,
        UUID goodsReceiptId,
        UUID purchaseOrderId,
        UUID poLineId,
        BigDecimal receivedQty
) {
}