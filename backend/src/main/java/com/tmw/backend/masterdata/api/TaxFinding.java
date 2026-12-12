package com.tmw.backend.masterdata.api;

import java.util.UUID;

/** Một phát hiện sai lệch thuế. BE-7 (ExceptionFactoryService) dùng để tạo MatchException. */
public record TaxFinding(
        TaxFindingType type,
        UUID invoiceLineId,
        UUID poLineId,
        String expected,
        String actual,
        String message
) {
    /** VAT_RATE_MISMATCH ứng với ExceptionType.TAX_RATE_MISMATCH của BE-7. */
    public enum TaxFindingType {
        TAX_CODE_MISMATCH,
        VAT_RATE_MISMATCH
    }
}
