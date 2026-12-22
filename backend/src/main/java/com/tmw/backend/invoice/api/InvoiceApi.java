package com.tmw.backend.invoice.api;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface InvoiceApi {

    Optional<InvoiceInfo> findById(UUID invoiceId);

    List<InvoiceLineInfo> findLinesByInvoiceId(UUID invoiceId);

    default Optional<UUID> findPurchaseOrderId(UUID invoiceId) {
        return Optional.empty();
    }

    default Map<UUID, UUID> findPoLineHintsByInvoiceId(UUID invoiceId) {
        return Map.of();
    }
}