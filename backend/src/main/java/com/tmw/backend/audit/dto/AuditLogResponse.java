package com.tmw.backend.audit.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tmw.backend.audit.entity.AuditLog;

public record AuditLogResponse(
        Long id,
        @JsonProperty("occurred_at") Instant occurredAt,
        @JsonProperty("actor_id") UUID actorId,
        @JsonProperty("actor_username") String actorUsername,
        @JsonProperty("actor_roles") List<String> actorRoles,
        String action,
        @JsonProperty("entity_type") String entityType,
        @JsonProperty("entity_id") UUID entityId,
        @JsonProperty("before_data") Map<String, Object> beforeData,
        @JsonProperty("after_data") Map<String, Object> afterData,
        @JsonProperty("request_id") String requestId,
        @JsonProperty("ip_address") String ipAddress
) {
    public static AuditLogResponse from(AuditLog e, String actorUsername) {
        return new AuditLogResponse(
                e.getId(),
                e.getOccurredAt(),
                e.getActorId(),
                actorUsername,
                e.getActorRoles(),
                e.getAction(),
                e.getEntityType(),
                e.getEntityId(),
                e.getBeforeData(),
                e.getAfterData(),
                e.getRequestId(),
                e.getIpAddress()
        );
    }
}