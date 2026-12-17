package com.tmw.backend.approval.service;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.entity.MatchException;
import com.tmw.backend.matchexception.repository.MatchExceptionRepository;
import com.tmw.backend.matching.api.MatchLifecycleApi;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.matching.api.MatchStatus;

import lombok.RequiredArgsConstructor;

/**
 * Precondition validator owned by BE-6 (Phase 3) enforcing approval readiness before
 * a MatchProposal can transition to APPROVED:
 * 1. Match must be in PROPOSED state.
 * 2. Associated Invoice must exist and be eligible to transition to APPROVED (MATCHED or EXCEPTION).
 * 3. No OPEN MatchException may remain unresolved on the Invoice/Match.
 */
@Component
@RequiredArgsConstructor
public class ApprovalPreconditionChecker {

    private final MatchLifecycleApi matchLifecycleApi;
    private final InvoiceRepository invoiceRepository;
    private final MatchExceptionRepository matchExceptionRepository;

    @Transactional(readOnly = true)
    public void assertCanApprove(UUID matchId) {
        if (matchId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "matchId không được để trống");
        }
        MatchProposal proposal = matchLifecycleApi.getMatch(matchId);
        assertCanApprove(proposal);
    }

    @Transactional(readOnly = true)
    public void assertCanApprove(MatchProposal proposal) {
        if (proposal == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy đề xuất đối chiếu (Match)");
        }

        // 1. Match phải đang ở trạng thái PROPOSED
        if (proposal.status() != MatchStatus.PROPOSED) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    String.format(
                            "Không thể phê duyệt Match %s đang ở trạng thái %s (yêu cầu PROPOSED)",
                            proposal.id(), proposal.status()
                    )
            );
        }

        // 2. Hóa đơn phải tồn tại và ở trạng thái hợp lệ để chuyển sang APPROVED
        Invoice invoice = invoiceRepository.findById(proposal.invoiceId())
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy hóa đơn: " + proposal.invoiceId()
                ));

        if (!invoice.getStatus().canTransitionTo(InvoiceStatus.APPROVED)) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    String.format(
                            "Không thể phê duyệt Match %s vì hóa đơn %s đang ở trạng thái %s (không thể chuyển sang APPROVED)",
                            proposal.id(), invoice.getId(), invoice.getStatus()
                    )
            );
        }

        // 3. Không được còn MatchException ở trạng thái OPEN
        List<MatchException> openExceptions = matchExceptionRepository.findAllByInvoiceIdAndStatus(
                proposal.invoiceId(),
                ExceptionStatus.OPEN
        );
        if (!openExceptions.isEmpty()) {
            String typesSummary = openExceptions.stream()
                    .map(ex -> ex.getExceptionType().name())
                    .distinct()
                    .collect(Collectors.joining(", "));
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    String.format(
                            "Không thể phê duyệt Match %s khi hóa đơn %s vẫn còn %d ngoại lệ OPEN chưa xử lý (%s)",
                            proposal.id(), proposal.invoiceId(), openExceptions.size(), typesSummary
                    )
            );
        }
    }
}

