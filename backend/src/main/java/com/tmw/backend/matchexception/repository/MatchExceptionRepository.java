package com.tmw.backend.matchexception.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.entity.MatchException;

public interface MatchExceptionRepository extends JpaRepository<MatchException, UUID> {

    @Query("""
            SELECT e FROM MatchException e
            WHERE e.invoiceId = :invoiceId
              AND e.exceptionType = :exceptionType
              AND e.status = com.tmw.backend.matchexception.api.ExceptionStatus.OPEN
              AND ((:invoiceLineId IS NULL AND e.invoiceLineId IS NULL) OR e.invoiceLineId = :invoiceLineId)
              AND ((:poLineId IS NULL AND e.poLineId IS NULL) OR e.poLineId = :poLineId)
            """)
    Optional<MatchException> findOpenByNaturalKey(
            @Param("invoiceId") UUID invoiceId,
            @Param("invoiceLineId") UUID invoiceLineId,
            @Param("poLineId") UUID poLineId,
            @Param("exceptionType") ExceptionType exceptionType
    );

    List<MatchException> findAllByInvoiceIdAndStatus(UUID invoiceId, ExceptionStatus status);

    List<MatchException> findAllByMatchIdAndStatus(UUID matchId, ExceptionStatus status);

    @Query("""
            SELECT e FROM MatchException e
            WHERE (:status IS NULL OR e.status = :status)
              AND (:type IS NULL OR e.exceptionType = :type)
              AND (
                    :cursorCreatedAt IS NULL
                    OR e.createdAt < :cursorCreatedAt
                    OR (e.createdAt = :cursorCreatedAt AND e.id < :cursorId)
                  )
            ORDER BY e.createdAt DESC, e.id DESC
            """)
    List<MatchException> findPageByFiltersWithCursor(
            @Param("status") ExceptionStatus status,
            @Param("type") ExceptionType type,
            @Param("cursorCreatedAt") Instant cursorCreatedAt,
            @Param("cursorId") UUID cursorId,
            Pageable pageable
    );
    @Query("""
            SELECT e FROM MatchException e
            WHERE e.status = com.tmw.backend.matchexception.api.ExceptionStatus.OPEN
              AND (:type IS NULL OR e.exceptionType = :type)
            ORDER BY e.createdAt DESC, e.id DESC
            """)
    List<MatchException> findOpenFirstPage(
            @Param("type") ExceptionType type,
            Pageable pageable
    );

    @Query("""
            SELECT e FROM MatchException e
            WHERE e.status = com.tmw.backend.matchexception.api.ExceptionStatus.OPEN
              AND (:type IS NULL OR e.exceptionType = :type)
              AND (
                    e.createdAt < :cursorCreatedAt
                    OR (e.createdAt = :cursorCreatedAt AND e.id < :cursorId)
                  )
            ORDER BY e.createdAt DESC, e.id DESC
            """)
    List<MatchException> findOpenAfterCursor(
            @Param("type") ExceptionType type,
            @Param("cursorCreatedAt") Instant cursorCreatedAt,
            @Param("cursorId") UUID cursorId,
            Pageable pageable
    );

    @Query("""
            SELECT e FROM MatchException e
            WHERE (:status IS NULL OR e.status = :status)
              AND (:type IS NULL OR e.exceptionType = :type)
            ORDER BY e.createdAt DESC, e.id DESC
            """)
    List<MatchException> findFirstPageByFilters(
            @Param("status") ExceptionStatus status,
            @Param("type") ExceptionType type,
            Pageable pageable
    );

    @Query("""
            SELECT e FROM MatchException e
            WHERE (:status IS NULL OR e.status = :status)
              AND (:type IS NULL OR e.exceptionType = :type)
              AND (
                    e.createdAt < :cursorCreatedAt
                    OR (e.createdAt = :cursorCreatedAt AND e.id < :cursorId)
                  )
            ORDER BY e.createdAt DESC, e.id DESC
            """)
    List<MatchException> findAfterCursorByFilters(
            @Param("status") ExceptionStatus status,
            @Param("type") ExceptionType type,
            @Param("cursorCreatedAt") Instant cursorCreatedAt,
            @Param("cursorId") UUID cursorId,
            Pageable pageable
    );
    List<MatchException> findAllByInvoiceIdAndStatusAndExceptionTypeIn(
        UUID invoiceId,
        ExceptionStatus status,
        Collection<ExceptionType> exceptionTypes
);

@Modifying(flushAutomatically = true)
@Query(value = """
        INSERT INTO match_exception (
            id, invoice_id, invoice_line_id, po_line_id, match_id,
            exception_type, status, message, details, version, created_at, updated_at
        ) VALUES (
            gen_random_uuid(),
            :invoiceId,
            CAST(:invoiceLineId AS uuid),
            CAST(:poLineId AS uuid),
            CAST(:matchId AS uuid),
            :exceptionType,
            'OPEN',
            :message,
            CAST(:detailsJson AS jsonb),
            0,
            now(),
            now()
        )
        ON CONFLICT (
            invoice_id,
            COALESCE(invoice_line_id, '00000000-0000-0000-0000-000000000000'::uuid),
            COALESCE(po_line_id, '00000000-0000-0000-0000-000000000000'::uuid),
            exception_type
        ) WHERE status::text = 'OPEN'::text
        DO NOTHING
        """, nativeQuery = true)
int insertOpenIfAbsent(
        @Param("invoiceId") UUID invoiceId,
        @Param("invoiceLineId") String invoiceLineId,
        @Param("poLineId") String poLineId,
        @Param("matchId") String matchId,
        @Param("exceptionType") String exceptionType,
        @Param("message") String message,
        @Param("detailsJson") String detailsJson
);
@Query("""
    SELECT e FROM MatchException e
    WHERE e.status = com.tmw.backend.matchexception.api.ExceptionStatus.OPEN
      AND e.poLineId IN :poLineIds
      AND e.exceptionType IN (
          com.tmw.backend.matchexception.api.ExceptionType.MISSING_GRN,
          com.tmw.backend.matchexception.api.ExceptionType.QTY_VARIANCE
      )
    """)
List<MatchException> findOpenGrnRelatedByPoLineIds(@Param("poLineIds") Collection<UUID> poLineIds);
}