package com.tmw.backend.goodsreceipt.api;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface GoodsReceiptApi {

    List<GoodsReceiptLineInfo> findLinesByPurchaseOrderIds(Collection<UUID> purchaseOrderIds);
}