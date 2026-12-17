package com.tmw.backend.posting.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import com.tmw.backend.posting.entity.JournalEntry;

public interface JournalEntryRepository
        extends JpaRepository<JournalEntry, UUID>, JpaSpecificationExecutor<JournalEntry> {

    Optional<JournalEntry> findByMatchId(UUID matchId);

    Optional<JournalEntry> findByInvoiceId(UUID invoiceId);

    Optional<JournalEntry> findByEntryNumberIgnoreCase(String entryNumber);

    boolean existsByMatchId(UUID matchId);

    boolean existsByInvoiceId(UUID invoiceId);

    boolean existsByEntryNumberIgnoreCase(String entryNumber);

    List<JournalEntry> findAllBySupplierIdOrderByPostingDateDesc(UUID supplierId);

    List<JournalEntry> findAllByPostingDateBetweenOrderByPostingDateAsc(LocalDate fromDate, LocalDate toDate);
}