package com.tmw.backend.posting.api;

import java.time.LocalDate;
import java.util.UUID;

public record PostMatchCommand(
        UUID matchId,
        UUID posterId,
        LocalDate postingDate,
        String description
) {
}