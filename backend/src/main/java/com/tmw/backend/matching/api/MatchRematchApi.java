package com.tmw.backend.matching.api;

import java.util.Optional;
import java.util.UUID;

public interface MatchRematchApi {

    Optional<MatchProposal> rematch(UUID invoiceId, UUID triggeredBy, String reason);
}