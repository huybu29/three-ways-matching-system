package com.tmw.backend.allocation.api;

import java.util.UUID;

public record PoLineCapacityChanged(
        UUID poLineId,
        CapacitySnapshot snapshot
) {
}