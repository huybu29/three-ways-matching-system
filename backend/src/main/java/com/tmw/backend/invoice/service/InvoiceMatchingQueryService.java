package com.tmw.backend.invoice.service;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceMatchingQueryApi;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class InvoiceMatchingQueryService implements InvoiceMatchingQueryApi {

    private final InvoiceRepository invoiceRepository;

    @Override
    @Transactional(readOnly = true)
    public InvoiceForMatching getForMatching(UUID invoiceId) {
        if (invoiceId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "invoiceId không được để trống");
        }
        Invoice invoice = invoiceRepository.findWithLinesById(invoiceId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy hóa đơn: " + invoiceId));

        List<Line> lines = invoice.getLines().stream()
                .sorted(Comparator.comparing(InvoiceLine::getLineNo))
                .map(InvoiceMatchingQueryService::toLine)
                .toList();

        return new InvoiceForMatching(
                invoice.getId(),
                invoice.getSupplierId(),
                invoice.getPurchaseOrderId(),
                invoice.getIssueDate(),
                invoice.getCurrency() == null ? null : invoice.getCurrency().name(),
                invoice.getStatus(),
                invoice.getTotal(),
                lines
        );
    }

    private static Line toLine(InvoiceLine l) {
        BigDecimal matched = l.getMatchedQty() == null ? BigDecimal.ZERO : l.getMatchedQty();
        return new Line(
                l.getId(),
                l.getLineNo(),
                l.getItemCode(),
                l.getQty(),
                matched,
                l.getQty().subtract(matched),
                l.getUnitPrice(),
                l.getVatRate(),
                l.getPoLineId()
        );
    }
}
