package com.tmw.backend.approval.api;

import java.util.UUID;

public record ApprovalDecisionCommand(
        UUID matchId,
        UUID actorId,
        String reason
) {
}