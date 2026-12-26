package com.tmw.backend.audit.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.audit.dto.AuditLogResponse;
import com.tmw.backend.audit.entity.AuditLog;
import com.tmw.backend.audit.repository.AuditLogRepository;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.common.pagination.CursorCodec;
import com.tmw.backend.common.pagination.CursorResponse;
import com.tmw.backend.identity.api.IdentityQueryApi;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AuditLogQueryService {

   private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("id"));

    private final AuditLogRepository auditLogRepository;
    private final IdentityQueryApi identityQueryApi;

    @Transactional(readOnly = true)
    public CursorResponse<AuditLogResponse> search(
            String entityType,
            UUID entityId,
            UUID actorId,
            String actorUsername,
            Instant from,
            Instant to,
            Integer limit,
            String cursor
    ) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        Specification<AuditLog> spec = (root, query, cb) -> cb.conjunction();

        if (entityType != null && !entityType.isBlank()) {
            String normalizedType = entityType.trim().toUpperCase();
            spec = spec.and((root, query, cb) -> cb.equal(cb.upper(root.get("entityType")), normalizedType));
        }
        if (entityId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("entityId"), entityId));
        }
        if (actorId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("actorId"), actorId));
        }
        if (actorUsername != null && !actorUsername.isBlank()) {
            Optional<UUID> namedActor = identityQueryApi.findUserIdByUsername(actorUsername);
            spec = spec.and((root, query, cb) -> namedActor
                    .map(id -> cb.equal(root.get("actorId"), id))
                    .orElseGet(cb::disjunction));
        }
        if (from != null) {
            spec = spec.and((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("occurredAt"), from));
        }
        if (to != null) {
            spec = spec.and((root, query, cb) -> cb.lessThanOrEqualTo(root.get("occurredAt"), to));
        }
        if (cursor != null && !cursor.isBlank()) {
            final Long lastId;
            try {
                lastId = Long.parseLong(cursor.trim());
            } catch (NumberFormatException ex) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Cursor phân trang không hợp lệ");
            }
            spec = spec.and((root, query, cb) -> cb.lessThan(root.get("id"), lastId));
        }

        List<AuditLog> logs = auditLogRepository
                .findAll(spec, PageRequest.of(0, normalizedLimit + 1, NEWEST_FIRST))
                .getContent();
        Set<UUID> actorIds = logs.stream()
                .map(AuditLog::getActorId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<UUID, String> usernames = identityQueryApi.findUsernames(actorIds);
        List<AuditLogResponse> rows = logs.stream()
                .map(log -> AuditLogResponse.from(
                        log, log.getActorId() == null ? null : usernames.get(log.getActorId())))
                .toList();

        return CursorResponse.of(
                rows,
                normalizedLimit,
                item -> String.valueOf(item.id())
        );
    }
}