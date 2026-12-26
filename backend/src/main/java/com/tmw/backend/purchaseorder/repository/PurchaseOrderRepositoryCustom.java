package com.tmw.backend.purchaseorder.repository;

import com.tmw.backend.purchaseorder.api.PoLineCandidateInfo;
import org.springframework.data.domain.Pageable;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface PurchaseOrderRepositoryCustom {

    List<PoLineCandidateInfo> searchOpenCandidates(
            UUID poIdRef,
            String poNumberRef,
            UUID poLineHint,
            UUID supplierId,
            String itemCode,
            LocalDate orderDateFrom,
            LocalDate orderDateTo,
            Pageable pageable
    );

    List<PoLineCandidateInfo> searchExhaustedCandidates(
            UUID poIdRef,
            UUID poLineHint,
            UUID supplierId,
            String itemCode,
            Pageable pageable
    );
}
