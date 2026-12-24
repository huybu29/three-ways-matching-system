package com.tmw.backend.matching.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.matching.api.MatchLineAllocationGateway;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

@Component
public class MatchLineAllocationGatewayImpl implements MatchLineAllocationGateway {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    @Transactional(readOnly = true)
    public List<MatchLineAllocationRecord> findByMatchIdOrderedByPoLine(UUID matchId) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT id,
                       po_line_id,
                       matched_qty,
                       ROUND(matched_qty * po_unit_price, 4) AS po_line_amount,
                       allocation_state
                FROM match_line
                WHERE match_id = :matchId
                ORDER BY po_line_id ASC, id ASC
                """)
                .setParameter("matchId", matchId)
                .getResultList();

        List<MatchLineAllocationRecord> result = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            result.add(new MatchLineAllocationRecord(
                    toUuid(r[0]),
                    toUuid(r[1]),
                    toScaledDecimal(r[2]),
                    toScaledDecimal(r[3]),
                    String.valueOf(r[4])
            ));
        }
        return result;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<MatchLineAllocationRecord> lockByIdForUpdate(UUID matchLineId) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT id,
                       po_line_id,
                       matched_qty,
                       ROUND(matched_qty * po_unit_price, 4) AS po_line_amount,
                       allocation_state
                FROM match_line
                WHERE id = :matchLineId
                FOR UPDATE
                """)
                .setParameter("matchLineId", matchLineId)
                .getResultList();

        if (rows.isEmpty()) {
            return Optional.empty();
        }
        Object[] r = rows.get(0);
        return Optional.of(new MatchLineAllocationRecord(
                toUuid(r[0]),
                toUuid(r[1]),
                toScaledDecimal(r[2]),
                toScaledDecimal(r[3]),
                String.valueOf(r[4])
        ));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int markAllocatedIfReserved(UUID matchLineId) {
        return entityManager.createNativeQuery("""
                UPDATE match_line
                SET allocation_state = 'ALLOCATED',
                    updated_at = NOW()
                WHERE id = :matchLineId
                  AND allocation_state = 'RESERVED'
                """)
                .setParameter("matchLineId", matchLineId)
                .executeUpdate();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int markReleasedIfReserved(UUID matchLineId) {
        return entityManager.createNativeQuery("""
                UPDATE match_line
                SET allocation_state = 'RELEASED',
                    updated_at = NOW()
                WHERE id = :matchLineId
                  AND allocation_state = 'RESERVED'
                """)
                .setParameter("matchLineId", matchLineId)
                .executeUpdate();
    }

    @Override
    @Transactional(readOnly = true)
    public List<PoLineMatchLineTotals> aggregateActiveTotalsByPoLine() {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT
                    po_line_id,
                    COALESCE(SUM(CASE WHEN allocation_state = 'RESERVED' THEN matched_qty ELSE 0 END), 0) AS reserved_qty,
                    COALESCE(SUM(CASE WHEN allocation_state = 'RESERVED' THEN ROUND(matched_qty * po_unit_price, 4) ELSE 0 END), 0) AS reserved_amount,
                    COALESCE(SUM(CASE WHEN allocation_state = 'ALLOCATED' THEN matched_qty ELSE 0 END), 0) AS allocated_qty,
                    COALESCE(SUM(CASE WHEN allocation_state = 'ALLOCATED' THEN ROUND(matched_qty * po_unit_price, 4) ELSE 0 END), 0) AS allocated_amount
                FROM match_line
                WHERE allocation_state IN ('RESERVED', 'ALLOCATED')
                GROUP BY po_line_id
                ORDER BY po_line_id ASC
                """)
                .getResultList();

        List<PoLineMatchLineTotals> totals = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            totals.add(new PoLineMatchLineTotals(
                    toUuid(r[0]),
                    toScaledDecimal(r[1]),
                    toScaledDecimal(r[2]),
                    toScaledDecimal(r[3]),
                    toScaledDecimal(r[4])
            ));
        }
        return totals;
    }

    private static UUID toUuid(Object value) {
        return (value instanceof UUID u) ? u : UUID.fromString(String.valueOf(value));
    }

    private static BigDecimal toScaledDecimal(Object value) {
        if (value == null) {
            return ZERO;
        }
        BigDecimal bd = (value instanceof BigDecimal b) ? b : new BigDecimal(String.valueOf(value));
        return bd.setScale(4, RoundingMode.HALF_UP);
    }
}