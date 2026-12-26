package com.tmw.backend.invoice.service;

import com.tmw.backend.matchexception.api.CreateMatchExceptionCommand;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import com.tmw.backend.matchexception.api.ExceptionType;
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
    private final ExceptionFactoryService exceptionFactoryService;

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

        // Hóa đơn trùng không được lưu, nên ngoại lệ gắn vào hóa đơn gốc để người dùng xác nhận bản nào đúng.
        // Mỗi hóa đơn gốc chỉ có một ngoại lệ trùng đang mở, dù bị nhập trùng bao nhiêu lần.
        boolean alreadyOpen = exceptionFactoryService.findOpenByInvoiceId(existingInvoiceId).stream()
                .anyMatch(ex -> ex.exceptionType() == ExceptionType.DUPLICATE_INVOICE);
        if (!alreadyOpen) {
            Map<String, Object> details = new LinkedHashMap<>(rejectedDetail);
            details.put("schema_version", "1.0");
            details.put("category", "DUPLICATE");
            exceptionFactoryService.createOrGetOpen(new CreateMatchExceptionCommand(
                    existingInvoiceId,
                    null,
                    null,
                    null,
                    ExceptionType.DUPLICATE_INVOICE,
                    "Có một hóa đơn khác vừa được nhập trùng mã số thuế, ký hiệu và số với hóa đơn này; "
                            + "bản nhập sau đã bị từ chối",
                    details
            ));
        }
    }
}