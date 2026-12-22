package com.tmw.backend.invoice.api;

import java.util.List;
import java.util.UUID;

public interface InvoiceLifecycleApi {

    InvoiceLifecycleSnapshot lockForMatching(UUID invoiceId);

    InvoiceLifecycleSnapshot startMatching(UUID invoiceId);

    InvoiceLifecycleSnapshot completeMatching(UUID invoiceId, boolean hasExceptions, String exceptionReason);

    List<InvoiceLineSnapshot> reserveMatchedQuantities(UUID invoiceId, List<InvoiceLineAllocationRequest> allocations);

    List<InvoiceLineSnapshot> releaseMatchedQuantities(UUID invoiceId, List<InvoiceLineAllocationRequest> allocations);

    List<InvoiceLineSnapshot> getLineSnapshots(UUID invoiceId);

    InvoiceLifecycleSnapshot markMatching(UUID invoiceId);

    InvoiceLifecycleSnapshot markMatched(UUID invoiceId);

    InvoiceLifecycleSnapshot markException(UUID invoiceId, String reason);

    InvoiceLifecycleSnapshot markApproved(UUID invoiceId, UUID approverId, String reason);

    InvoiceLifecycleSnapshot markPosted(UUID invoiceId, UUID posterId);

    InvoiceLifecycleSnapshot markRejected(UUID invoiceId, String reason);

    InvoiceLifecycleSnapshot markVoid(UUID invoiceId, String reason);

    InvoiceLifecycleSnapshot resetToReceived(UUID invoiceId);

    InvoiceLifecycleSnapshot abortMatching(UUID invoiceId, String reason);
}