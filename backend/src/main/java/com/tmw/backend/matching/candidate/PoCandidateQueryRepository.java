package com.tmw.backend.matching.candidate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.tmw.backend.purchaseorder.PoStatus;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;

public interface PoCandidateQueryRepository extends JpaRepository<PurchaseOrderLine, UUID> {

    record PoLineProjection(
            UUID poId,
            String poNumber,
            LocalDate orderDate,
            PoStatus poStatus,
            UUID supplierId,
            UUID poLineId,
            Integer lineNo,
            String itemCode,
            String description,
            BigDecimal orderedQty,
            BigDecimal unitPrice,
            BigDecimal remainingCapacityQty,
            BigDecimal remainingCapacityAmount,
            BigDecimal totalReceivedGrnQty
    ) {
    }

    record GrnLineProjection(
            UUID grnId,
            String grnNumber,
            LocalDate receivedDate,
            UUID grnLineId,
            UUID poLineId,
            BigDecimal receivedQty
    ) {
    }

    record ConsumedQtyProjection(
            UUID targetId,
            BigDecimal consumedQty
    ) {
    }

    @Query("""
            SELECT new com.tmw.backend.matching.candidate.PoCandidateQueryRepository$PoLineProjection(
                po.id,
                po.poNumber,
                po.orderDate,
                po.status,
                po.supplierId,
                pol.id,
                pol.lineNo,
                pol.itemCode,
                pol.description,
                cap.orderedQty,
                pol.unitPrice,
                (cap.orderedQty - cap.allocatedQty - cap.reservedQty),
                (cap.orderedAmount - cap.allocatedAmount - cap.reservedAmount),
                cap.receivedQty
            )
            FROM PurchaseOrderLine pol
            JOIN pol.purchaseOrder po
            JOIN PoLineCapacity cap ON cap.poLineId = pol.id
            WHERE po.status <> com.tmw.backend.purchaseorder.PoStatus.CLOSED
              AND (cap.orderedQty - cap.allocatedQty - cap.reservedQty) > 0
              AND (:poIdRef IS NULL OR po.id = :poIdRef)
              AND (:poNumberRef IS NULL OR UPPER(po.poNumber) = :poNumberRef)
              AND (:poLineHint IS NULL OR pol.id = :poLineHint)
              AND (:supplierId IS NULL OR po.supplierId = :supplierId)
              AND (:itemCode IS NULL OR pol.itemCode = :itemCode)
              AND (:orderDateFrom IS NULL OR po.orderDate >= :orderDateFrom)
              AND (:orderDateTo IS NULL OR po.orderDate <= :orderDateTo)
            ORDER BY po.orderDate ASC, pol.lineNo ASC
            """)
    List<PoLineProjection> searchOpenCandidates(
            @Param("poIdRef") UUID poIdRef,
            @Param("poNumberRef") String poNumberRef,
            @Param("poLineHint") UUID poLineHint,
            @Param("supplierId") UUID supplierId,
            @Param("itemCode") String itemCode,
            @Param("orderDateFrom") LocalDate orderDateFrom,
            @Param("orderDateTo") LocalDate orderDateTo,
            Pageable pageable
    );

    @Query("""
            SELECT new com.tmw.backend.matching.candidate.PoCandidateQueryRepository$GrnLineProjection(
                g.id,
                g.grnNumber,
                g.receivedDate,
                gl.id,
                gl.poLineId,
                gl.receivedQty
            )
            FROM GoodsReceiptLine gl
            JOIN gl.goodsReceipt g
            WHERE gl.poLineId IN :poLineIds
            ORDER BY g.receivedDate ASC, g.createdAt ASC, gl.id ASC
            """)
    List<GrnLineProjection> findGrnLinesByPoLineIds(@Param("poLineIds") Collection<UUID> poLineIds);

    @Query("""
            SELECT new com.tmw.backend.matching.candidate.PoCandidateQueryRepository$ConsumedQtyProjection(
                ml.grnLineId,
                COALESCE(SUM(ml.matchedQty), 0)
            )
            FROM MatchLine ml
            WHERE ml.grnLineId IN :grnLineIds
              AND ml.allocationState <> com.tmw.backend.matching.api.AllocationState.RELEASED
            GROUP BY ml.grnLineId
            """)
    List<ConsumedQtyProjection> sumActiveConsumedQtyByGrnLineIds(@Param("grnLineIds") Collection<UUID> grnLineIds);

    @Query("""
            SELECT new com.tmw.backend.matching.candidate.PoCandidateQueryRepository$ConsumedQtyProjection(
                ml.poLineId,
                COALESCE(SUM(ml.matchedQty), 0)
            )
            FROM MatchLine ml
            WHERE ml.poLineId IN :poLineIds
              AND ml.grnLineId IS NULL
              AND ml.allocationState <> com.tmw.backend.matching.api.AllocationState.RELEASED
            GROUP BY ml.poLineId
            """)
    List<ConsumedQtyProjection> sumUnlinkedActiveQtyByPoLineIds(@Param("poLineIds") Collection<UUID> poLineIds);
}