package com.tmw.backend.audit.api;

import java.util.Map;

public interface AuditSnapshotProvider {
    Map<String, Object> toSnapshotMap(Object target);
}