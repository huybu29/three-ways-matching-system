package com.tmw.backend.approval.service;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.approval.api.ApprovalDecisionCommand;
import com.tmw.backend.approval.api.ApprovalService;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.common.etag.IfMatchContext;
import com.tmw.backend.invoice.api.InvoiceApi;
import com.tmw.backend.invoice.api.InvoiceInfo;
import com.tmw.backend.matching.api.MatchLifecycleApi;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.posting.api.ActorPrincipal;
import com.tmw.backend.posting.sod.SoDGuard;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ApprovalServiceImpl implements ApprovalService {

    private final MatchLifecycleApi matchLifecycleApi;
    private final InvoiceApi invoiceApi;
    private final CapacityAllocationService capacityAllocationService;
    private final ApprovalPreconditionChecker approvalPreconditionChecker;
    private final SoDGuard soDGuard;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    @Transactional
    public MatchProposal approveMatch(ApprovalDecisionCommand command) {
        validateCommand(command, false);
        MatchProposal current = matchLifecycleApi.getMatch(command.matchId());

        IfMatchContext.verifyVersion(current.version());
        approvalPreconditionChecker.assertCanApprove(current);
        assertApprovalSegregationOfDuties(current.invoiceId(), current.id(), command.actorId());

        if (current.hasVarianceException() && (command.reason() == null || command.reason().isBlank())) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Match còn sai lệch dung sai (has_variance_exception=true), bắt buộc nhập lý do phê duyệt"
            );
        }

        // Bỏ @Audited ở đây; MatchLifecycleServiceImpl.markApproved đã ghi duy nhất 1 bản ghi APPROVE_MATCH
        return matchLifecycleApi.markApproved(current.id(), command.actorId(), command.reason());
    }

    @Override
    @Transactional
    public MatchProposal rejectMatch(ApprovalDecisionCommand command) {
        validateCommand(command, true);
        MatchProposal current = matchLifecycleApi.getMatch(command.matchId());

        IfMatchContext.verifyVersion(current.version());
        if (current.status() != MatchStatus.PROPOSED && current.status() != MatchStatus.APPROVED) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Chỉ được từ chối Match ở trạng thái PROPOSED/APPROVED, hiện tại: " + current.status()
            );
        }

        assertApprovalSegregationOfDuties(current.invoiceId(), current.id(), command.actorId());

        capacityAllocationService.releaseAll(current.id());
        // Flush PoStatusUpdater (nếu có) trước khi clear cache để markRejected đọc match_line = RELEASED mới nhất
        entityManager.flush();
        entityManager.clear();

        return matchLifecycleApi.markRejected(current.id(), command.actorId(), command.reason());
    }

    @Override
    @Transactional(readOnly = true)
    public void assertApprovalSegregationOfDuties(UUID invoiceId, UUID matchId, UUID approverId) {
        if (approverId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Thiếu thông tin người phê duyệt (approverId)");
        }

        MatchProposal match = matchLifecycleApi.getMatch(matchId);
        soDGuard.checkApprove(match, new ActorPrincipal(approverId, null, Set.of()));

        InvoiceInfo invoice = invoiceApi.findById(invoiceId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy hóa đơn: " + invoiceId
                ));
        if (approverId.equals(invoice.createdBy())) {
            throw new BusinessException(
                    ErrorCode.SOD_VIOLATION,
                    "Vi phạm SoD: Người phê duyệt không được trùng với người tạo hóa đơn"
            );
        }
    }

    private static void validateCommand(ApprovalDecisionCommand command, boolean requireReason) {
        if (command == null || command.matchId() == null || command.actorId() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Thiếu matchId hoặc actorId trong yêu cầu phê duyệt");
        }
        if (requireReason && (command.reason() == null || command.reason().isBlank())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Bắt buộc nhập lý do (reason) khi từ chối đối chiếu");
        }
    }
}