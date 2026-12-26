package com.tmw.backend.approval.service;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceApi;
import com.tmw.backend.invoice.api.InvoiceInfo;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionQueryApi;
import com.tmw.backend.matching.api.MatchLifecycleApi;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.matching.api.MatchStatus;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class ApprovalPreconditionChecker {

    private final MatchLifecycleApi matchLifecycleApi;
    private final InvoiceApi invoiceApi;
    private final MatchExceptionQueryApi matchExceptionQueryApi;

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

        if (proposal.status() != MatchStatus.PROPOSED) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    String.format(
                            "Không thể phê duyệt Match %s đang ở trạng thái %s (yêu cầu PROPOSED)",
                            proposal.id(), proposal.status()
                    )
            );
        }

        InvoiceInfo invoice = invoiceApi.findById(proposal.invoiceId())
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy hóa đơn: " + proposal.invoiceId()
                ));

        if (!invoice.status().canTransitionTo(InvoiceStatus.APPROVED)) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    String.format(
                            "Không thể phê duyệt Match %s vì hóa đơn %s đang ở trạng thái %s (không thể chuyển sang APPROVED)",
                            proposal.id(), invoice.id(), invoice.status()
                    )
            );
        }

        List<ExceptionType> openExceptionTypes = matchExceptionQueryApi.findTypesByInvoiceIdAndStatus(
                proposal.invoiceId(),
                ExceptionStatus.OPEN
        );
        if (!openExceptionTypes.isEmpty()) {
            String typesSummary = openExceptionTypes.stream()
                    .map(ExceptionType::name)
                    .distinct()
                    .collect(Collectors.joining(", "));
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    String.format(
                            "Không thể phê duyệt Match %s khi hóa đơn %s vẫn còn %d ngoại lệ OPEN chưa xử lý (%s)",
                            proposal.id(), proposal.invoiceId(), openExceptionTypes.size(), typesSummary
                    )
            );
        }

        invoiceApi.assertFullyMatched(proposal.invoiceId());
    }
}