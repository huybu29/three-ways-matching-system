package com.tmw.backend.masterdata.api;

import java.util.UUID;
import java.util.Optional;

public interface SupplierApi {
    boolean existsById(UUID supplierId);
    Optional<SupplierInfo> findById(UUID supplierId);
}