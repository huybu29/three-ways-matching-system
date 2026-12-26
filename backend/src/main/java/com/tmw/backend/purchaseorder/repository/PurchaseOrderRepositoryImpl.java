package com.tmw.backend.purchaseorder.repository;

import com.tmw.backend.purchaseorder.api.PoLineCandidateInfo;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import org.springframework.data.domain.Pageable;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class PurchaseOrderRepositoryImpl implements PurchaseOrderRepositoryCustom {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public List<PoLineCandidateInfo> searchOpenCandidates(
            UUID poIdRef,
            String poNumberRef,
            UUID poLineHint,
            UUID supplierId,
            String itemCode,
            LocalDate orderDateFrom,
            LocalDate orderDateTo,
            Pageable pageable
    ) {
        return searchCandidates(true, poIdRef, poNumberRef, poLineHint, supplierId, itemCode,
                orderDateFrom, orderDateTo, pageable);
    }

    @Override
    public List<PoLineCandidateInfo> searchExhaustedCandidates(
            UUID poIdRef,
            UUID poLineHint,
            UUID supplierId,
            String itemCode,
            Pageable pageable
    ) {
        return searchCandidates(false, poIdRef, null, poLineHint, supplierId, itemCode, null, null, pageable);
    }

    private List<PoLineCandidateInfo> searchCandidates(
            boolean hasRemainingQty,
            UUID poIdRef,
            String poNumberRef,
            UUID poLineHint,
            UUID supplierId,
            String itemCode,
            LocalDate orderDateFrom,
            LocalDate orderDateTo,
            Pageable pageable
    ) {
        StringBuilder jpql = new StringBuilder("""
                SELECT new com.tmw.backend.purchaseorder.api.PoLineCandidateInfo(
                    po.id,
                    po.poNumber,
                    po.orderDate,
                    po.status,
                    po.supplierId,
                    pol.id,
                    pol.lineNo,
                    pol.itemCode,
                    pol.itemCategory,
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
                """);
        jpql.append(" AND (cap.orderedQty - cap.allocatedQty - cap.reservedQty) ")
                .append(hasRemainingQty ? "> 0" : "<= 0");

        Map<String, Object> params = new LinkedHashMap<>();

        if (poIdRef != null) {
            jpql.append(" AND po.id = :poIdRef");
            params.put("poIdRef", poIdRef);
        }
        if (poNumberRef != null && !poNumberRef.isBlank()) {
            jpql.append(" AND UPPER(po.poNumber) = :poNumberRef");
            params.put("poNumberRef", poNumberRef.trim().toUpperCase(Locale.ROOT));
        }
        if (poLineHint != null) {
            jpql.append(" AND pol.id = :poLineHint");
            params.put("poLineHint", poLineHint);
        }
        if (supplierId != null) {
            jpql.append(" AND po.supplierId = :supplierId");
            params.put("supplierId", supplierId);
        }
        if (itemCode != null && !itemCode.isBlank()) {
            jpql.append(" AND pol.itemCode = :itemCode");
            params.put("itemCode", itemCode);
        }
        if (orderDateFrom != null) {
            jpql.append(" AND po.orderDate >= :orderDateFrom");
            params.put("orderDateFrom", orderDateFrom);
        }
        if (orderDateTo != null) {
            jpql.append(" AND po.orderDate <= :orderDateTo");
            params.put("orderDateTo", orderDateTo);
        }

        jpql.append(" ORDER BY po.orderDate ASC, pol.lineNo ASC");

        TypedQuery<PoLineCandidateInfo> query = entityManager.createQuery(jpql.toString(), PoLineCandidateInfo.class);
        params.forEach(query::setParameter);

        if (pageable != null && pageable.isPaged()) {
            query.setFirstResult((int) pageable.getOffset());
            query.setMaxResults(pageable.getPageSize());
        }

        return query.getResultList();
    }
}
