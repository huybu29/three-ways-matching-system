package com.tmw.backend.invoice.api;

import java.util.UUID;

/**
 * Phát đồng bộ trong transaction hủy hóa đơn, trước khi hóa đơn chuyển sang VOID.
 */
public record InvoiceVoidingEvent(
        UUID invoiceId,
        UUID actorId,
        String reason
) {
}
