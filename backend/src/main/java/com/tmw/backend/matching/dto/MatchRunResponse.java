package com.tmw.backend.matching.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matching.api.MatchProposal;

public record MatchRunResponse(
        UUID invoiceId,
        InvoiceStatus invoiceStatus,
        Long invoiceVersion,
        MatchProposal match,
        List<MatchExceptionDto> exceptions,
        int totalLinesProcessed,
        int reservedPairCount,
        int capacityExceededCount,
        int missingPoCount,
        int missingGrnCount,
        int varianceExceptionCount,
        BigDecimal overallConfidence,
        Instant runAt
) {
    public String toEtag() {
        if (match == null || match.version() == null) {
            return null;
        }
        return "\"" + match.version() + "\"";
    }
}