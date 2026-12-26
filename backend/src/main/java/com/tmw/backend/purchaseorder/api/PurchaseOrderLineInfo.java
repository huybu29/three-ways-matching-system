package com.tmw.backend.purchaseorder.api;

import java.math.BigDecimal;
import java.util.UUID;

public record PurchaseOrderLineInfo(
        UUID id,
        UUID purchaseOrderId,
        BigDecimal unitPrice,
        BigDecimal orderedQty,
        String currencyCode,
        BigDecimal vatRate,
        String itemCategory
) {
    public PurchaseOrderLineInfo(
            UUID id,
            UUID purchaseOrderId,
            BigDecimal unitPrice,
            BigDecimal orderedQty,
            String currencyCode,
            BigDecimal vatRate
    ) {
        this(id, purchaseOrderId, unitPrice, orderedQty, currencyCode, vatRate, null);
    }

    public PurchaseOrderLineInfo(UUID id, UUID purchaseOrderId, BigDecimal unitPrice) {
        this(id, purchaseOrderId, unitPrice, null, null, null);
    }

    public PurchaseOrderLineInfo(
            UUID id,
            UUID purchaseOrderId,
            BigDecimal unitPrice,
            BigDecimal orderedQty,
            String currencyCode
    ) {
        this(id, purchaseOrderId, unitPrice, orderedQty, currencyCode, null);
    }
}