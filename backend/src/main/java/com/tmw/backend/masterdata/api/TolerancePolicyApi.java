package com.tmw.backend.masterdata.api;

import java.util.Optional;
import java.util.UUID;

public interface TolerancePolicyApi {
    Optional<TolerancePolicyInfo> findInfoById(UUID policyId);
}