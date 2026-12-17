package com.tmw.backend.purchaseorder.repository;

import com.tmw.backend.purchaseorder.PoStatus;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import com.tmw.backend.purchaseorder.api.PoLineCandidateInfo;

public interface PurchaseOrderRepository
        extends JpaRepository<PurchaseOrder, UUID>, JpaSpecificationExecutor<PurchaseOrder> {

    boolean existsByPoNumberIgnoreCase(String poNumber);

    Optional<PurchaseOrder> findByPoNumberIgnoreCase(String poNumber);

    @EntityGraph(attributePaths = "lines")
    Optional<PurchaseOrder> findWithLinesById(UUID id);

    @EntityGraph(attributePaths = "lines")
    Optional<PurchaseOrder> findWithLinesByPoNumberIgnoreCase(String poNumber);

    @EntityGraph(attributePaths = "lines")
    List<PurchaseOrder> findAllBySupplierIdAndStatus(UUID supplierId, PoStatus status);

    @Query("""
            SELECT l.purchaseOrder.id
            FROM PurchaseOrderLine l
            WHERE l.id = :poLineId
            """)
    Optional<UUID> findPurchaseOrderIdByLineId(@Param("poLineId") UUID poLineId);

    @Query("""
            SELECT l
            FROM PurchaseOrderLine l
            JOIN FETCH l.purchaseOrder po
            WHERE l.id IN :poLineIds
            """)
    List<PurchaseOrderLine> findLinesWithPoByIds(@Param("poLineIds") Collection<UUID> poLineIds);
    @Query("""
            SELECT new com.tmw.backend.purchaseorder.api.PoLineCandidateInfo(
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
    List<PoLineCandidateInfo> searchOpenCandidates(
            @Param("poIdRef") UUID poIdRef,
            @Param("poNumberRef") String poNumberRef,
            @Param("poLineHint") UUID poLineHint,
            @Param("supplierId") UUID supplierId,
            @Param("itemCode") String itemCode,
            @Param("orderDateFrom") LocalDate orderDateFrom,
            @Param("orderDateTo") LocalDate orderDateTo,
            Pageable pageable
    );

}