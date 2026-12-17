package com.tmw.backend.invoice.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import com.tmw.backend.invoice.entity.Invoice;

public interface InvoiceRepository extends JpaRepository<Invoice, UUID>, JpaSpecificationExecutor<Invoice> {

    @EntityGraph(attributePaths = "lines")
    Optional<Invoice> findWithLinesById(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "0"))
    @Query("SELECT i FROM Invoice i WHERE i.id = :id")
    Optional<Invoice> findByIdForUpdateNoWait(@Param("id") UUID id);

    @Query("""
            SELECT i
            FROM Invoice i, Supplier s
            WHERE i.supplierId = s.id
              AND LOWER(TRIM(s.taxCode)) = LOWER(TRIM(:taxCode))
              AND UPPER(TRIM(i.invoiceSeries)) = UPPER(TRIM(:invoiceSeries))
              AND TRIM(i.invoiceNumber) = TRIM(:invoiceNumber)
              AND i.status <> com.tmw.backend.invoice.api.InvoiceStatus.VOID
            """)
    List<Invoice> findActiveDuplicatesByTaxCodeAndSeriesAndNumber(
            @Param("taxCode") String taxCode,
            @Param("invoiceSeries") String invoiceSeries,
            @Param("invoiceNumber") String invoiceNumber
    );
}