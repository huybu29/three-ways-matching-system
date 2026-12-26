
package com.tmw.backend.matching.service;

import com.tmw.backend.matchexception.api.MatchExceptionDto;
import java.util.stream.Collectors;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.audit.api.AuditContextHolder;
import com.tmw.backend.audit.api.AuditSnapshotProvider;
import com.tmw.backend.audit.api.Audited;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceApi;
import com.tmw.backend.invoice.api.InvoiceInfo;
import com.tmw.backend.invoice.api.InvoiceLifecycleApi;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import com.tmw.backend.matching.api.MatchLifecycleApi;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.matching.entity.Match;
import com.tmw.backend.matching.repository.MatchProposalRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MatchLifecycleServiceImpl implements MatchLifecycleApi {

    private final MatchProposalRepository matchProposalRepository;
    private final InvoiceApi invoiceApi;
    private final MatchStateMachine matchStateMachine;
    private final InvoiceLifecycleApi invoiceLifecycleApi;
    private final AuditSnapshotProvider auditSnapshotProvider;
    private final ExceptionFactoryService exceptionFactoryService;
    @Override
    @Transactional(readOnly = true)
    public MatchProposal getMatch(UUID matchId) {
        return loadMatchWithLinesOrThrow(matchId).toProposal();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MatchProposal> findActiveMatchByInvoiceId(UUID invoiceId) {
        if (invoiceId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "invoiceId không được để trống");
        }
        return matchProposalRepository.findByInvoiceIdOrderByCreatedAtDesc(invoiceId).stream()
                .filter(match -> match.getStatus().isActive())
                .findFirst()
                .map(match -> loadMatchWithLinesOrThrow(match.getId()).toProposal());
    }

    @Override
    @Transactional
    @Audited(action = "PROPOSE_MATCH", entityType = "MATCH", entityId = "#matchId")
    public MatchProposal markProposed(UUID matchId) {
        Match match = loadMatchWithLinesOrThrow(matchId);
        if (match.getStatus() != MatchStatus.PROPOSED) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    String.format(
                            "Chỉ có thể đồng bộ hóa đơn sang MATCHED khi Match đang ở PROPOSED (hiện tại: %s)",
                            match.getStatus()
                    )
            );
        }

        InvoiceInfo invoice = invoiceApi.findById(match.getInvoiceId())
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy hóa đơn: " + match.getInvoiceId()
                ));

        if (invoice.status() != InvoiceStatus.MATCHING) {
         invoiceLifecycleApi.markMatching(invoice.id());
     }
        List<MatchExceptionDto> open = exceptionFactoryService.findOpenByInvoiceId(invoice.id());
        if (open.isEmpty() && !match.isHasVarianceException()) {
            invoiceLifecycleApi.markMatched(invoice.id());
        } else {
            invoiceLifecycleApi.markException(invoice.id(), buildExceptionReason(open));
        }
        return match.toProposal();
    }

    @Override
    @Transactional
    @Audited(action = "APPROVE_MATCH", entityType = "MATCH", entityId = "#matchId")
    public MatchProposal markApproved(UUID matchId, UUID approverId, String reason) {
        Match match = loadMatchWithLinesOrThrow(matchId);
        captureBefore(match);

        matchStateMachine.approve(match, approverId, reason);
        invoiceLifecycleApi.markApproved(match.getInvoiceId(), approverId, reason);
        Match saved = matchProposalRepository.saveAndFlush(match);
        return saved.toProposal();
    }

    @Override
    @Transactional
    @Audited(action = "POST_MATCH", entityType = "MATCH", entityId = "#matchId")
    public MatchProposal markPosted(UUID matchId, UUID posterId) {
        Match match = loadMatchWithLinesOrThrow(matchId);
        captureBefore(match);

        match.markHeaderAllocated(); // PHẢI đặt trước matchStateMachine.post()
        matchStateMachine.post(match, posterId);
        invoiceLifecycleApi.markPosted(match.getInvoiceId(), posterId);
        Match saved = matchProposalRepository.saveAndFlush(match);
        return saved.toProposal();
    }

    @Override
    @Transactional
    @Audited(action = "REJECT_MATCH", entityType = "MATCH", entityId = "#matchId")
    public MatchProposal markRejected(UUID matchId, UUID actorId, String reason) {
        Match match = loadMatchWithLinesOrThrow(matchId);
        captureBefore(match);

        match.markHeaderReleased(); // PHẢI đặt trước matchStateMachine.reject()
        matchStateMachine.reject(match, actorId, reason);
        invoiceLifecycleApi.markRejected(match.getInvoiceId(), reason);
        Match saved = matchProposalRepository.saveAndFlush(match);
        return saved.toProposal();
    }

    @Override
    @Transactional
    @Audited(action = "CANCEL_MATCH", entityType = "MATCH", entityId = "#matchId")
    public MatchProposal markCancelled(UUID matchId, UUID actorId, String reason) {
        Match match = loadMatchWithLinesOrThrow(matchId);
        captureBefore(match);

        match.markHeaderReleased(); // PHẢI đặt trước matchStateMachine.cancel()
        matchStateMachine.cancel(match, actorId, reason);
        exceptionFactoryService.dismissOpenExceptionsByMatchId(matchId, reason);
        invoiceLifecycleApi.resetToReceived(match.getInvoiceId());
        Match saved = matchProposalRepository.saveAndFlush(match);
        return saved.toProposal();
    }

    private static String buildExceptionReason(List<MatchExceptionDto> open) {
        String types = open.stream()
                .map(ex -> ex.exceptionType().name())
                .distinct()
                .collect(Collectors.joining(", "));
        return types.isEmpty()
                ? "Phát hiện chênh lệch ngoài dung sai khi ghép thủ công"
                : String.format("Phát hiện %d ngoại lệ khi ghép thủ công: %s", open.size(), types);
    }

    private void captureBefore(Match match) {
        AuditContextHolder.setManualBeforeSnapshot(
                auditSnapshotProvider.toSnapshotMap(match.toProposal())
        );
    }

    private Match loadMatchWithLinesOrThrow(UUID matchId) {
        if (matchId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "matchId không được để trống");
        }
        return matchProposalRepository.findWithLinesById(matchId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy bản ghi đối chiếu (Match): " + matchId
                ));
    }
}