package com.tmw.backend.masterdata.api;

import java.util.UUID;

public record SupplierInfo(
        UUID id,
        String taxCode
) {
}