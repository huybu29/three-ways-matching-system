package com.tmw.backend.matching.api;

import java.util.UUID;

public interface ToleranceOverrideRecorder {
    MatchProposal recordOverride(UUID matchId, UUID invoiceLineId, UUID actorId, String reason);
}