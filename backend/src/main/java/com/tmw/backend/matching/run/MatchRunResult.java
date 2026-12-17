package com.tmw.backend.matching.run;

import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.matchexception.api.MatchExceptionDto;

import java.util.List;
import java.util.UUID;

/**
 * Kết quả một lượt Auto-Match.
 *
 * @param invoiceId     hóa đơn được đối chiếu
 * @param invoiceStatus trạng thái hóa đơn sau lượt chạy (MATCHED hoặc EXCEPTION)
 * @param match         đề xuất AUTO vừa tạo; null nếu không dòng nào ghép được
 * @param exceptions    ngoại lệ phát sinh (lệch giá/tiền, thiếu GRN, vượt hạn mức, không có ứng viên)
 * @param grnRequired   chính sách dung sai của NCC có bắt buộc GRN (3 chiều) hay không
 */
public record MatchRunResult(
        UUID invoiceId,
        InvoiceStatus invoiceStatus,
        MatchProposal match,
        List<MatchExceptionDto> exceptions,
        boolean grnRequired
) {
    public MatchRunResult {
        exceptions = exceptions == null ? List.of() : List.copyOf(exceptions);
    }
}
