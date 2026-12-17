package com.tmw.backend.matching.candidate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.tmw.backend.matching.entity.MatchLine;

public interface PoCandidateQueryRepository extends JpaRepository<MatchLine, UUID> {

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