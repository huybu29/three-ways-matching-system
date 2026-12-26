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

    /**
     * Dòng PO đúng NCC và mã hàng nhưng đã dùng hết hạn mức số lượng. Dùng để phân biệt
     * "vượt hạn mức" với "không có PO" khi {@link #searchOpenCandidates} không trả ứng viên nào.
     */
    Optional<PoLineCandidateInfo> findExhaustedCandidate(
            UUID poIdRef, UUID poLineHint, UUID supplierId, String itemCode
    );
}