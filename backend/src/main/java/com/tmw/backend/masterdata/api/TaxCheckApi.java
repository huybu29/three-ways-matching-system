package com.tmw.backend.masterdata.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.tmw.backend.matchexception.api.MatchExceptionDto;

public interface TaxCheckApi {

    record LineVat(UUID invoiceLineId, UUID poLineId, BigDecimal invoiceVatRate, BigDecimal poVatRate) {
    }

    List<MatchExceptionDto> checkAndRecord(
            UUID invoiceId,
            UUID matchId,
            UUID supplierId,
            String invoiceTaxCode,
            List<LineVat> lines
    );

    List<MatchExceptionDto> checkVatRatesAndRecord(
            UUID invoiceId,
            UUID matchId,
            List<LineVat> lines
    );
}