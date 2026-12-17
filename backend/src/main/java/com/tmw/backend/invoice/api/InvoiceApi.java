package com.tmw.backend.invoice.api;

import java.util.Optional;
import java.util.UUID;

public interface InvoiceApi {
    Optional<InvoiceInfo> findById(UUID invoiceId);
}