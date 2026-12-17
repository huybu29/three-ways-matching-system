package com.tmw.backend.approval.api;

import java.util.UUID;

import com.tmw.backend.matching.api.MatchProposal;

public interface ApprovalService {

    /**
     * Phê duyệt đề xuất đối chiếu (kèm kiểm tra nguyên tắc phân tách nhiệm vụ SoD:
     * người phê duyệt không được trùng với người tạo hóa đơn hoặc người đề xuất đối chiếu).
     */
    MatchProposal approveMatch(ApprovalDecisionCommand command);

    /**
     * Từ chối đề xuất đối chiếu, giải phóng hạn mức đã giữ chỗ và chuyển hóa đơn sang REJECTED.
     */
    MatchProposal rejectMatch(ApprovalDecisionCommand command);

    /**
     * Kiểm tra quy tắc SoD cho bước phê duyệt.
     */
    void assertApprovalSegregationOfDuties(UUID invoiceId, UUID matchId, UUID approverId);
}