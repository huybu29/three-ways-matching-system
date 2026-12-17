package com.tmw.backend.invoice.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Đọc dữ liệu hóa đơn cần cho engine đối chiếu (match-runs) mà không lộ entity Invoice ra ngoài module.
 * InvoiceLifecycleApi.getLineSnapshots chỉ có số lượng; engine còn cần đơn giá, thuế suất, PO gợi ý.
 *
 * <p>Chủ sở hữu: BE-4. Bản đầu tiên do BE-5 viết (file mới, không sửa code hiện có); BE-4 review.</p>
 */
public interface InvoiceMatchingQueryApi {

    /** Ném RESOURCE_NOT_FOUND nếu không có hóa đơn. Gọi sau InvoiceLifecycleApi.lockForMatching. */
    InvoiceForMatching getForMatching(UUID invoiceId);

    record InvoiceForMatching(
            UUID invoiceId,
            UUID supplierId,
            UUID purchaseOrderIdHint,
            LocalDate issueDate,
            String currency,
            InvoiceStatus status,
            BigDecimal total,
            List<Line> lines
    ) {
        public InvoiceForMatching {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }
    }

    /**
     * @param unmatchedQty qty − matched_qty (phần còn cần ghép)
     * @param poLineIdHint invoice_line.po_line_id nếu người nhập đã chỉ định
     */
    record Line(
            UUID invoiceLineId,
            int lineNo,
            String itemCode,
            BigDecimal qty,
            BigDecimal matchedQty,
            BigDecimal unmatchedQty,
            BigDecimal unitPrice,
            BigDecimal vatRate,
            UUID poLineIdHint
    ) {
    }
}
