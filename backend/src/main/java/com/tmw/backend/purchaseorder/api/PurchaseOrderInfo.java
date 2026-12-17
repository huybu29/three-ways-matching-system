package com.tmw.backend.purchaseorder.api;

import java.util.UUID;

public record PurchaseOrderInfo(
        UUID id,
        String poNumber,
        String currencyCode
) {
}