package com.tmw.backend.invoice.service;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.audit.api.AuditLogPublisher;
import com.tmw.backend.invoice.dto.CreateInvoiceRequest;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class RejectedInvoiceAuditRecorder {

    private final AuditLogPublisher auditLogPublisher;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordDuplicateRejected(
            UUID existingInvoiceId,
            String supplierTaxCode,
            CreateInvoiceRequest request
    ) {
        Map<String, Object> rejectedDetail = new LinkedHashMap<>();
        rejectedDetail.put("outcome", "REJECTED_DUPLICATE_INVOICE");
        rejectedDetail.put("existing_invoice_id", existingInvoiceId.toString());
        rejectedDetail.put("supplier_id", request.supplierId().toString());
        rejectedDetail.put("supplier_tax_code", supplierTaxCode);
        rejectedDetail.put("invoice_series", request.invoiceSeries().trim().toUpperCase(Locale.ROOT));
        rejectedDetail.put("invoice_number", request.invoiceNumber().trim());
        rejectedDetail.put("issue_date", request.issueDate().toString());

        auditLogPublisher.publish(
                "INVOICE",
                "REJECT_DUPLICATE",
                existingInvoiceId,
                null,
                rejectedDetail
        );
    }
}