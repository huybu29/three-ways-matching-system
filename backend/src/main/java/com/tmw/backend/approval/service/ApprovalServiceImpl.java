package com.tmw.backend.approval.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.approval.api.ApprovalDecisionCommand;
import com.tmw.backend.approval.api.ApprovalService;
import com.tmw.backend.audit.api.Audited;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.matching.api.MatchLifecycleApi;
import com.tmw.backend.matching.api.MatchProposal;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ApprovalServiceImpl implements ApprovalService {

    private final MatchLifecycleApi matchLifecycleApi;
    private final InvoiceRepository invoiceRepository;
    private final CapacityAllocationService capacityAllocationService;
    private final ApprovalPreconditionChecker approvalPreconditionChecker;

    @Override
    @Transactional
    @Audited(action = "APPROVE_MATCH", entityType = "MATCH", entityId = "#command.matchId()")
    public MatchProposal approveMatch(ApprovalDecisionCommand command) {
        validateCommand(command, false);
        MatchProposal current = matchLifecycleApi.getMatch(command.matchId());

        assertApprovalSegregationOfDuties(current.invoiceId(), current.id(), command.actorId());
        approvalPreconditionChecker.assertCanApprove(current);

        // Giai đoạn 4: bổ sung kiểm tra điều kiện phê duyệt ngoại lệ (hasVarianceException -> bắt buộc reason)
        // và cập nhật trạng thái ExceptionRecord liên quan trước khi chốt APPROVED.
        throw new UnsupportedOperationException("Khung ApprovalService.approveMatch - hoàn thiện nghiệp vụ ở Giai đoạn 4");
    }

    @Override
    @Transactional
    @Audited(action = "REJECT_MATCH", entityType = "MATCH", entityId = "#command.matchId()")
    public MatchProposal rejectMatch(ApprovalDecisionCommand command) {
        validateCommand(command, true);
        MatchProposal current = matchLifecycleApi.getMatch(command.matchId());

        assertApprovalSegregationOfDuties(current.invoiceId(), current.id(), command.actorId());

        // Giai đoạn 4: hoàn thiện giải phóng hạn mức reserved (capacityAllocationService.release)
        // và đồng bộ trạng thái REJECTED qua matchLifecycleApi.markRejected.
        throw new UnsupportedOperationException("Khung ApprovalService.rejectMatch - hoàn thiện nghiệp vụ ở Giai đoạn 4");
    }

    @Override
    @Transactional(readOnly = true)
    public void assertApprovalSegregationOfDuties(UUID invoiceId, UUID matchId, UUID approverId) {
        if (approverId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Thiếu thông tin người phê duyệt (approverId)");
        }

        MatchProposal match = matchLifecycleApi.getMatch(matchId);
        if (approverId.equals(match.proposedBy())) {
            throw new BusinessException(
                    ErrorCode.SOD_VIOLATION,
                    "Vi phạm SoD: Người phê duyệt không được trùng với người đề xuất đối chiếu"
            );
        }

        Invoice invoice = invoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy hóa đơn: " + invoiceId
                ));
        if (approverId.equals(invoice.getCreatedBy())) {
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