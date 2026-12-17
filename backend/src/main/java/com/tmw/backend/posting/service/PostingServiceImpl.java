package com.tmw.backend.posting.service;

import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.audit.api.Audited;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceApi;
import com.tmw.backend.invoice.api.InvoiceInfo;
import com.tmw.backend.matching.api.MatchLifecycleApi;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.posting.api.PostMatchCommand;
import com.tmw.backend.posting.api.PostingService;
import com.tmw.backend.posting.entity.PostingResult;
import com.tmw.backend.posting.mapper.JournalEntryMapper;
import com.tmw.backend.posting.repository.JournalEntryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PostingServiceImpl implements PostingService {

    private final MatchLifecycleApi matchLifecycleApi;
    private final InvoiceApi invoiceApi;
    private final CapacityAllocationService capacityAllocationService;
    private final JournalEntryRepository journalEntryRepository;
    private final JournalEntryMapper journalEntryMapper;

    @Override
    @Transactional
    @Audited(action = "POST_MATCH", entityType = "MATCH", entityId = "#command.matchId()")
    public PostingResult postMatch(PostMatchCommand command) {
        if (command == null || command.matchId() == null || command.posterId() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Thiếu matchId hoặc posterId khi hạch toán");
        }

        assertPostingSegregationOfDuties(command.matchId(), command.posterId());

        // Giai đoạn 4: hoàn thiện:
        // 1. Chuyển reserved -> allocated trên từng dòng PO qua capacityAllocationService.confirm(...)
        // 2. Chuyển Match & Invoice sang POSTED qua matchLifecycleApi.markPosted(...)
        // 3. Sinh JournalEntry, lưu qua journalEntryRepository và gắn PaymentInstruction
        throw new UnsupportedOperationException("Khung PostingService.postMatch - hoàn thiện nghiệp vụ ở Giai đoạn 4");
    }

    @Override
    @Transactional(readOnly = true)
    public void assertPostingSegregationOfDuties(UUID matchId, UUID posterId) {
        if (posterId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Thiếu thông tin người hạch toán (posterId)");
        }

        MatchProposal match = matchLifecycleApi.getMatch(matchId);
        if (posterId.equals(match.approvedBy())) {
            throw new BusinessException(
                    ErrorCode.SOD_VIOLATION,
                    "Vi phạm SoD: Người hạch toán (Poster) không được trùng với người phê duyệt (Approver)"
            );
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PostingResult> findByMatchId(UUID matchId) {
        if (matchId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "matchId không được để trống");
        }
        return journalEntryRepository.findByMatchId(matchId)
                .map(journalEntryMapper::toPostingResult);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PostingResult> findByInvoiceId(UUID invoiceId) {
        if (invoiceId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "invoiceId không được để trống");
        }
        return journalEntryRepository.findByInvoiceId(invoiceId)
                .map(journalEntryMapper::toPostingResult);
    }
}