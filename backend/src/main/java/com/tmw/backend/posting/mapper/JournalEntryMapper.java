package com.tmw.backend.posting.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.posting.entity.JournalEntry;
import com.tmw.backend.posting.entity.PostingResult;

@Component
public class JournalEntryMapper {

    public PostingResult toPostingResult(JournalEntry entry) {
        return toPostingResult(entry, MatchStatus.POSTED, InvoiceStatus.POSTED);
    }

    public PostingResult toPostingResult(
            JournalEntry entry,
            MatchStatus matchStatus,
            InvoiceStatus invoiceStatus
    ) {
        if (entry == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "JournalEntry không được null khi ánh xạ PostingResult");
        }
        return new PostingResult(
                entry.getId(),
                entry.getEntryNumber(),
                entry.getMatchId(),
                entry.getInvoiceId(),
                matchStatus != null ? matchStatus : MatchStatus.POSTED,
                invoiceStatus != null ? invoiceStatus : InvoiceStatus.POSTED,
                entry.getPostingDate(),
                entry.getCurrency(),
                entry.getTotalAmount(),
                entry.getPaymentInstructionId(),
                entry.getPostedBy(),
                entry.getPostedAt() != null ? entry.getPostedAt().toInstant() : null
        );
    }

    public List<PostingResult> toPostingResults(List<JournalEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        return entries.stream()
                .map(this::toPostingResult)
                .toList();
    }

    public JournalEntry toNewEntity(
            String entryNumber,
            MatchProposal match,
            Invoice invoice,
            LocalDate postingDate,
            BigDecimal postedAmount,
            BigDecimal vatAmount,
            UUID posterId,
            String description
    ) {
        if (match == null || invoice == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "MatchProposal và Invoice không được null");
        }
        LocalDate effectiveDate = postingDate != null ? postingDate : LocalDate.now();
        BigDecimal effectiveTotal = postedAmount != null ? postedAmount : invoice.getTotal();
        BigDecimal effectiveVat = vatAmount != null ? vatAmount : invoice.getVatAmount();

        return new JournalEntry(
                entryNumber,
                match.id(),
                invoice.getId(),
                invoice.getSupplierId(),
                effectiveDate,
                invoice.getCurrency(),
                effectiveTotal,
                effectiveVat,
                posterId,
                description
        );
    }
}