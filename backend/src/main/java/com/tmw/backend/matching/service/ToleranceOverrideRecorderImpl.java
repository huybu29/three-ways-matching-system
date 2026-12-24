package com.tmw.backend.matching.service;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.matching.api.ToleranceOverrideRecorder;
import com.tmw.backend.matching.entity.Match;
import com.tmw.backend.matching.entity.MatchLine;
import com.tmw.backend.matching.repository.MatchProposalRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ToleranceOverrideRecorderImpl implements ToleranceOverrideRecorder {

    private final MatchProposalRepository matchRepository;

    @Override
    @Transactional
    public MatchProposal recordOverride(UUID matchId, UUID invoiceLineId, UUID actorId, String reason) {
        if (matchId == null || actorId == null || reason == null || reason.isBlank()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Thiếu matchId, actorId hoặc lý do khi OVERRIDE_TOLERANCE"
            );
        }

        Match match = matchRepository.findByIdForUpdate(matchId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy Match: " + matchId
                ));
        if (match.getStatus() != MatchStatus.PROPOSED) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Chỉ được OVERRIDE_TOLERANCE khi Match đang ở trạng thái PROPOSED"
            );
        }

        List<MatchLine> targets = match.getLines().stream()
                .filter(l -> invoiceLineId == null || l.getInvoiceLineId().equals(invoiceLineId))
                .filter(l -> Boolean.FALSE.equals(l.getWithinTolerance()))
                .toList();

        if (targets.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Không tìm thấy dòng lệch dung sai cần override trên Match: " + matchId
            );
        }

        targets.forEach(line -> line.overrideTolerance(actorId, reason));
        match.recalculateSummary();

        Match saved = matchRepository.saveAndFlush(match);
        return saved.toProposal();
    }
}