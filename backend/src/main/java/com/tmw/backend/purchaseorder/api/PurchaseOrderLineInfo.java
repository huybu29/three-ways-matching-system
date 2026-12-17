package com.tmw.backend.purchaseorder.api;

import java.math.BigDecimal;
import java.util.UUID;

public record PurchaseOrderLineInfo(
        UUID id,
        UUID purchaseOrderId,
        BigDecimal unitPrice
) {
}