package com.tmw.backend.matching.candidate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record CandidateSearchCriteria(
        UUID poIdReference,
        String poNumberReference,
        UUID invoiceLinePoLineIdHint,
        UUID supplierId,
        String itemCode,
        LocalDate orderDateFrom,
        LocalDate orderDateTo,
        BigDecimal invoiceUnitPrice,
        BigDecimal requestedQty,
        BigDecimal priceTolerancePct,
        BigDecimal qtyTolerancePct,
        boolean requireGrn,
        Integer maxResults
) {
    public static final int DEFAULT_MAX_RESULTS = 20;
    public static final int HARD_MAX_RESULTS = 100;
    public static final BigDecimal DEFAULT_PRICE_TOLERANCE_PCT = new BigDecimal("2.0000");
    public static final BigDecimal DEFAULT_QTY_TOLERANCE_PCT = new BigDecimal("5.0000");

    public int normalizedMaxResults() {
        if (maxResults == null || maxResults <= 0) {
            return DEFAULT_MAX_RESULTS;
        }
        return Math.min(maxResults, HARD_MAX_RESULTS);
    }

    public BigDecimal effectivePriceTolerancePct() {
        return priceTolerancePct != null ? priceTolerancePct : DEFAULT_PRICE_TOLERANCE_PCT;
    }

    public BigDecimal effectiveQtyTolerancePct() {
        return qtyTolerancePct != null ? qtyTolerancePct : DEFAULT_QTY_TOLERANCE_PCT;
    }
}