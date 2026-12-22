package com.tmw.backend.allocation.api;

import java.time.Instant;
import java.util.List;

public record ReconciliationReport(
        Instant checkedAt,
        int totalLinesChecked,
        List<CapacityDrift> drifts
) {
    public ReconciliationReport {
        drifts = (drifts == null) ? List.of() : List.copyOf(drifts);
    }

    public boolean hasDrift() {
        return !drifts.isEmpty();
    }
}