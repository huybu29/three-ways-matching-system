package com.tmw.backend.posting.api;

import java.util.Optional;
import java.util.UUID;

import com.tmw.backend.posting.entity.PostingResult;

public interface PostingService {

    /**
     * Hạch toán đề xuất đối chiếu đã phê duyệt (APPROVED -> POSTED):
     * kiểm tra SoD (Poster != Approver), xác nhận phân bổ hạn mức (reserved -> allocated),
     * sinh bút toán JournalEntry và khởi tạo lệnh thanh toán.
     */
    PostingResult postMatch(PostMatchCommand command);

    /**
     * Kiểm tra quy tắc SoD cho bước hạch toán.
     */
    void assertPostingSegregationOfDuties(UUID matchId, UUID posterId);

    Optional<PostingResult> findByMatchId(UUID matchId);

    Optional<PostingResult> findByInvoiceId(UUID invoiceId);
}