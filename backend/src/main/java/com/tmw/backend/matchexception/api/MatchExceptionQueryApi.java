package com.tmw.backend.matchexception.api;

import java.util.List;
import java.util.UUID;

public interface MatchExceptionQueryApi {
    List<ExceptionType> findTypesByInvoiceIdAndStatus(UUID invoiceId, ExceptionStatus status);
}