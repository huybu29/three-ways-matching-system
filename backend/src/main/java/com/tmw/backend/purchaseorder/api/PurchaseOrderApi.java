package com.tmw.backend.purchaseorder.api;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PurchaseOrderApi {

    boolean existsById(UUID purchaseOrderId);

    Optional<PurchaseOrderInfo> findById(UUID purchaseOrderId);

    List<PurchaseOrderLineInfo> findLinesByIds(Collection<UUID> lineIds);

    List<PoLineCandidateInfo> searchOpenCandidates(
            UUID poIdRef,
            String poNumberRef,
            UUID poLineHint,
            UUID supplierId,
            String itemCode,
            LocalDate orderDateFrom,
            LocalDate orderDateTo,
            int limit
    );
}