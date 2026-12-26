package com.tmw.backend.purchaseorder.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import com.tmw.backend.purchaseorder.PoStatus;

public record PoLineCandidateInfo(
        UUID poId,
        String poNumber,
        LocalDate orderDate,
        PoStatus poStatus,
        UUID supplierId,
        UUID poLineId,
        Integer lineNo,
        String itemCode,
        String itemCategory,
        String description,
        BigDecimal orderedQty,
        BigDecimal unitPrice,
        BigDecimal remainingCapacityQty,
        BigDecimal remainingCapacityAmount,
        BigDecimal totalReceivedGrnQty
) {
}