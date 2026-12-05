package com.tmw.backend.matching.service;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceLifecycleApi;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.repository.InvoiceRepository;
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
    private final InvoiceRepository invoiceRepository;
    private final MatchStateMachine matchStateMachine;
    private final InvoiceLifecycleApi invoiceLifecycleApi;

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

        Invoice invoice = invoiceRepository.findById(match.getInvoiceId())
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy hóa đơn: " + match.getInvoiceId()
                ));

        if (invoice.getStatus() == InvoiceStatus.RECEIVED) {
            invoiceLifecycleApi.markMatching(invoice.getId());
        }
        invoiceLifecycleApi.markMatched(invoice.getId());
        return match.toProposal();
    }

    @Override
    @Transactional
    public MatchProposal markApproved(UUID matchId, UUID approverId, String reason) {
        Match match = loadMatchWithLinesOrThrow(matchId);
        matchStateMachine.approve(match, approverId, reason);
        Match saved = matchProposalRepository.saveAndFlush(match);

        invoiceLifecycleApi.markApproved(saved.getInvoiceId(), approverId, reason);
        return saved.toProposal();
    }

    @Override
    @Transactional
    public MatchProposal markPosted(UUID matchId, UUID posterId) {
        Match match = loadMatchWithLinesOrThrow(matchId);
        matchStateMachine.post(match, posterId);
        Match saved = matchProposalRepository.saveAndFlush(match);

        invoiceLifecycleApi.markPosted(saved.getInvoiceId(), posterId);
        return saved.toProposal();
    }

    @Override
    @Transactional
    public MatchProposal markRejected(UUID matchId, UUID actorId, String reason) {
        Match match = loadMatchWithLinesOrThrow(matchId);
        matchStateMachine.reject(match, actorId, reason);
        Match saved = matchProposalRepository.saveAndFlush(match);

        invoiceLifecycleApi.markRejected(saved.getInvoiceId(), reason);
        return saved.toProposal();
    }

    @Override
    @Transactional
    public MatchProposal markCancelled(UUID matchId, UUID actorId, String reason) {
        Match match = loadMatchWithLinesOrThrow(matchId);
        matchStateMachine.cancel(match, actorId, reason);
        Match saved = matchProposalRepository.saveAndFlush(match);

        invoiceLifecycleApi.resetToReceived(saved.getInvoiceId());
        return saved.toProposal();
    }

    private Match loadMatchWithLinesOrThrow(UUID matchId) {
        if (matchId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "matchId không được để trống");
        }
        return matchProposalRepository.findWithLinesById(matchId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy bản ghi đối chiếu (Match): " + matchId
                ));
    }
}