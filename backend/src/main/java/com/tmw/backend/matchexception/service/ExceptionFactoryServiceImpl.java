package com.tmw.backend.matchexception.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tmw.backend.audit.api.AuditContext;
import com.tmw.backend.audit.api.AuditContextHolder;
import com.tmw.backend.audit.api.AuditLogCapturedEvent;
import com.tmw.backend.audit.api.AuditSnapshotProvider;
import com.tmw.backend.audit.api.Audited;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.matchexception.api.CreateMatchExceptionCommand;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matchexception.entity.MatchException;
import com.tmw.backend.matchexception.repository.MatchExceptionRepository;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class ExceptionFactoryServiceImpl implements ExceptionFactoryService {

    public static final UUID SYSTEM_ACTOR_ID = UUID.fromString("00000000-0000-0000-0000-000000000000");

    private final MatchExceptionRepository exceptionRepository;
    private final AuditSnapshotProvider auditSnapshotMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;
    public ExceptionFactoryServiceImpl(MatchExceptionRepository exceptionRepository) {
    this(exceptionRepository, null, null, null);
}

public ExceptionFactoryServiceImpl(
        MatchExceptionRepository exceptionRepository,
        AuditSnapshotProvider auditSnapshotMapper
) {
    this(exceptionRepository, auditSnapshotMapper, null, null);
}

public ExceptionFactoryServiceImpl(
        MatchExceptionRepository exceptionRepository,
        AuditSnapshotProvider auditSnapshotMapper,
        ApplicationEventPublisher eventPublisher
) {
    this(exceptionRepository, auditSnapshotMapper, eventPublisher, null);
}

@Autowired
public ExceptionFactoryServiceImpl(
        MatchExceptionRepository exceptionRepository,
        AuditSnapshotProvider auditSnapshotMapper,
        ApplicationEventPublisher eventPublisher,
        ObjectMapper objectMapper
) {
    this.exceptionRepository = exceptionRepository;
    this.auditSnapshotMapper = auditSnapshotMapper;
    this.eventPublisher = eventPublisher;
    this.objectMapper = (objectMapper != null)
            ? objectMapper
            : new ObjectMapper().findAndRegisterModules();
}

    @Override
    @Transactional
    @Audited(action = "UPSERT_OPEN_EXCEPTION", entityType = "MATCH_EXCEPTION")
    public MatchExceptionDto createOrGetOpen(CreateMatchExceptionCommand command) {
        UpsertOutcome outcome = upsertOpenCore(command);
        if (outcome.beforeData() != null) {
            AuditContextHolder.setManualBeforeSnapshot(outcome.beforeData());
        }
        return outcome.dto();
    }
    @Override
    @Transactional(readOnly = true)
    public List<MatchExceptionDto> findOpenByInvoiceId(UUID invoiceId) {
        if (invoiceId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "invoiceId không được để trống");
        }
        return exceptionRepository.findAllByInvoiceIdAndStatus(invoiceId, ExceptionStatus.OPEN).stream()
                .map(MatchException::toDto)
                .toList();
    }
    @Override
    @Transactional
    public List<MatchExceptionDto> createBatchIdempotent(List<CreateMatchExceptionCommand> commands) {
        if (commands == null || commands.isEmpty()) {
            return List.of();
        }

        Map<NaturalKey, CreateMatchExceptionCommand> deduplicated = new LinkedHashMap<>();
        for (CreateMatchExceptionCommand command : commands) {
            if (command == null) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "CreateMatchExceptionCommand không được null");
            }
            NaturalKey key = new NaturalKey(
                    command.invoiceId(),
                    command.invoiceLineId(),
                    command.poLineId(),
                    command.exceptionType()
            );
            deduplicated.put(key, command);
        }

        List<MatchExceptionDto> results = new ArrayList<>(deduplicated.size());
        AuditContext ctx = AuditContextHolder.getContextOrFallback();
        for (CreateMatchExceptionCommand command : deduplicated.values()) {
            UpsertOutcome outcome = upsertOpenCore(command);
            if (outcome.mutated()) {
                publishAuditEvent(
                        ctx.actorId(),
                        ctx.actorRoles(),
                        "UPSERT_OPEN_EXCEPTION",
                        outcome.dto().id(),
                        outcome.beforeData(),
                        toAuditMap(outcome.dto()),
                        ctx
                );
            }
            results.add(outcome.dto());
        }
        return List.copyOf(results);
    }

    @Override
@Transactional
public int autoCloseOpenExceptions(UUID invoiceId, UUID actorId, String reason) {
    return autoCloseOpenExceptions(invoiceId, actorId, reason, null);
}

@Override
@Transactional
public int autoCloseOpenExceptions(
        UUID invoiceId,
        UUID actorId,
        String reason,
        Set<ExceptionType> closableTypes
) {
    if (invoiceId == null) {
        throw new BusinessException(ErrorCode.VALIDATION_ERROR, "invoiceId không được để trống");
    }
    if (closableTypes != null && closableTypes.isEmpty()) {
        return 0;
    }
    List<MatchException> openExceptions = (closableTypes == null)
            ? exceptionRepository.findAllByInvoiceIdAndStatus(invoiceId, ExceptionStatus.OPEN)
            : exceptionRepository.findAllByInvoiceIdAndStatusAndExceptionTypeIn(
                    invoiceId, ExceptionStatus.OPEN, closableTypes
            );
    return waiveAll(openExceptions, actorId, reason);
}

@Override
@Transactional
public int waiveOpenExceptions(Collection<UUID> exceptionIds, UUID actorId, String reason) {
    if (exceptionIds == null || exceptionIds.isEmpty()) {
        return 0;
    }
    List<MatchException> openExceptions = exceptionRepository.findAllById(exceptionIds).stream()
            .filter(ex -> ex.getStatus() == ExceptionStatus.OPEN)
            .toList();
    return waiveAll(openExceptions, actorId, reason);
}

private int waiveAll(List<MatchException> openExceptions, UUID actorId, String reason) {
    UUID effectiveActorId = (actorId != null) ? actorId : SYSTEM_ACTOR_ID;
    String effectiveReason = (reason == null || reason.isBlank())
            ? "Tự động đóng ngoại lệ sau khi đối chiếu lại thành công"
            : reason.trim();

    if (openExceptions.isEmpty()) {
        return 0;
    }

    var beforeSnapshots = openExceptions.stream()
            .map(ex -> toAuditMap(ex.toDto()))
            .toList();

    for (MatchException ex : openExceptions) {
        ex.waive(effectiveActorId, effectiveReason);
    }
    List<MatchException> saved = exceptionRepository.saveAllAndFlush(openExceptions);

    AuditContext ctx = AuditContextHolder.getContextOrFallback();
    List<String> roles = (actorId == null) ? List.of("SYSTEM") : ctx.actorRoles();
    for (int i = 0; i < saved.size(); i++) {
        MatchExceptionDto afterDto = saved.get(i).toDto();
        publishAuditEvent(
                effectiveActorId,
                roles,
                "WAIVE_EXCEPTION",
                afterDto.id(),
                beforeSnapshots.get(i),
                toAuditMap(afterDto),
                ctx
        );
    }
    return saved.size();
}

    @Override
    @Transactional
    public int dismissOpenExceptionsByMatchId(UUID matchId, String reason) {
        if (matchId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "matchId không được để trống");
        }
        String effectiveReason = (reason == null || reason.isBlank())
                ? "Tự động hủy ngoại lệ do Match bị hủy (system)"
                : reason.trim();

        List<MatchException> openExceptions = exceptionRepository
                .findAllByMatchIdAndStatus(matchId, ExceptionStatus.OPEN);

        if (openExceptions.isEmpty()) {
            return 0;
        }

        var beforeSnapshots = openExceptions.stream()
                .map(ex -> toAuditMap(ex.toDto()))
                .toList();

        for (MatchException ex : openExceptions) {
            ex.dismiss(SYSTEM_ACTOR_ID, effectiveReason);
        }
        List<MatchException> saved = exceptionRepository.saveAllAndFlush(openExceptions);

        AuditContext ctx = AuditContextHolder.getContextOrFallback();
        for (int i = 0; i < saved.size(); i++) {
            MatchExceptionDto afterDto = saved.get(i).toDto();
            publishAuditEvent(
                    SYSTEM_ACTOR_ID,
                    List.of("SYSTEM"),
                    "DISMISS_EXCEPTION",
                    afterDto.id(),
                    beforeSnapshots.get(i),
                    toAuditMap(afterDto),
                    ctx
            );
        }
        return saved.size();
    }

    private UpsertOutcome upsertOpenCore(CreateMatchExceptionCommand command) {
    if (command == null) {
        throw new BusinessException(ErrorCode.VALIDATION_ERROR, "CreateMatchExceptionCommand không được null");
    }
    if (command.invoiceId() == null || command.exceptionType() == null
            || command.message() == null || command.message().isBlank()) {
        throw new BusinessException(
                ErrorCode.VALIDATION_ERROR,
                "invoiceId, exceptionType và message không được để trống"
        );
    }

    Map<String, Object> normalizedDetails = normalizeDetails(command.exceptionType(), command.details());

    Optional<MatchException> existingOpen = exceptionRepository.findOpenByNaturalKey(
            command.invoiceId(),
            command.invoiceLineId(),
            command.poLineId(),
            command.exceptionType()
    );

    if (existingOpen.isPresent()) {
        MatchException current = existingOpen.get();
        Map<String, Object> before = toAuditMap(current.toDto());
        current.refreshOpenContext(command.matchId(), command.message(), normalizedDetails);
        MatchException updated = exceptionRepository.saveAndFlush(current);
        return new UpsertOutcome(updated.toDto(), before, true);
    }

    String detailsJson = serializeDetails(normalizedDetails);
    int inserted = exceptionRepository.insertOpenIfAbsent(
        command.invoiceId(),
        command.invoiceLineId() != null ? command.invoiceLineId().toString() : null,
        command.poLineId() != null ? command.poLineId().toString() : null,
        command.matchId() != null ? command.matchId().toString() : null,
        command.exceptionType().name(),
        command.message().trim(),
        detailsJson
);

    MatchExceptionDto persisted = exceptionRepository.findOpenByNaturalKey(
                    command.invoiceId(),
                    command.invoiceLineId(),
                    command.poLineId(),
                    command.exceptionType()
            )
            .map(MatchException::toDto)
            .orElseThrow(() -> new BusinessException(
                    ErrorCode.LOCK_CONFLICT,
                    "Ngoại lệ OPEN vừa bị thay đổi đồng thời cho hóa đơn " + command.invoiceId()
            ));

    return new UpsertOutcome(persisted, null, inserted > 0);
}

private String serializeDetails(Map<String, Object> details) {
    try {
        return objectMapper.writeValueAsString(details);
    } catch (JsonProcessingException ex) {
        throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không thể tuần tự hóa details của ngoại lệ");
    }
}

    private void publishAuditEvent(
            UUID actorId,
            List<String> actorRoles,
            String action,
            UUID entityId,
            Map<String, Object> beforeData,
            Map<String, Object> afterData,
            AuditContext ctx
    ) {
        if (eventPublisher == null || entityId == null) {
            return;
        }
        eventPublisher.publishEvent(new AuditLogCapturedEvent(
                Instant.now(),
                actorId,
                actorRoles,
                action,
                "MATCH_EXCEPTION",
                entityId,
                beforeData,
                afterData,
                ctx.requestId(),
                ctx.ipAddress()
        ));
    }

    private Map<String, Object> toAuditMap(MatchExceptionDto dto) {
        if (dto == null) {
            return null;
        }
        if (auditSnapshotMapper != null) {
            return auditSnapshotMapper.toSnapshotMap(dto);
        }
        Map<String, Object> fallback = new LinkedHashMap<>();
        fallback.put("id", dto.id() != null ? dto.id().toString() : null);
        fallback.put("invoiceId", dto.invoiceId() != null ? dto.invoiceId().toString() : null);
        fallback.put("matchId", dto.matchId() != null ? dto.matchId().toString() : null);
        fallback.put("exceptionType", dto.exceptionType() != null ? dto.exceptionType().name() : null);
        fallback.put("status", dto.status() != null ? dto.status().name() : null);
        fallback.put("resolvedBy", dto.resolvedBy() != null ? dto.resolvedBy().toString() : null);
        fallback.put("resolvedAt", dto.resolvedAt() != null ? dto.resolvedAt().toString() : null);
        fallback.put("resolutionNote", dto.resolutionNote());
        return fallback;
    }

    private Map<String, Object> normalizeDetails(ExceptionType type, Map<String, Object> rawDetails) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (rawDetails != null) {
            result.putAll(rawDetails);
        }

        Object expected = firstNonNull(
                result.get("expected"),
                result.get("expected_value"),
                type == ExceptionType.MISSING_GRN ? result.get("required_qty") : null,
                type == ExceptionType.CAPACITY_EXCEEDED ? result.get("available_capacity_qty") : null,
                (type == ExceptionType.MISSING_PO || type == ExceptionType.NO_CANDIDATE_PO) ? "MATCHING_PO" : null
        );
        Object actual = firstNonNull(
                result.get("actual"),
                result.get("actual_value"),
                type == ExceptionType.MISSING_GRN ? result.get("available_grn_qty") : null,
                type == ExceptionType.CAPACITY_EXCEEDED ? result.get("requested_qty") : null,
                (type == ExceptionType.MISSING_PO || type == ExceptionType.NO_CANDIDATE_PO) ? "NO_PO_FOUND" : null
        );

        result.putIfAbsent("expected", expected);
        result.putIfAbsent("actual", actual);
        result.putIfAbsent("expected_value", expected);
        result.putIfAbsent("actual_value", actual);
        result.putIfAbsent("suggested_action", defaultSuggestedAction(type));
        return result;
    }

    private static Object firstNonNull(Object... candidates) {
        for (Object candidate : candidates) {
            if (candidate != null) {
                return candidate;
            }
        }
        return null;
    }

    private String defaultSuggestedAction(ExceptionType type) {
        if (type == null) {
            return "REVIEW_EXCEPTION";
        }
        return switch (type) {
            case PRICE_VARIANCE -> "REVIEW_PRICE_VARIANCE";
            case QTY_VARIANCE -> "VERIFY_QUANTITY_AND_GRN";
            case MISSING_GRN -> "WAIT_OR_CONFIRM_GRN";
            case CAPACITY_EXCEEDED -> "ADJUST_ALLOCATION_OR_PO";
            case TAX_RATE_MISMATCH -> "VERIFY_VAT_RATE";
            case TAX_CODE_MISMATCH -> "VERIFY_TAX_CODE";
            case NO_CANDIDATE_PO -> "CHECK_PO_OR_MANUAL_MATCH";
            case AMOUNT_VARIANCE -> "REVIEW_AMOUNT_VARIANCE";
            case MISSING_PO -> "LINK_OR_CREATE_PO";
            case DUPLICATE_INVOICE -> "CHECK_DUPLICATE_INVOICE";
            case CURRENCY_MISMATCH -> "VERIFY_CURRENCY";
        };
    }

    private record NaturalKey(
            UUID invoiceId,
            UUID invoiceLineId,
            UUID poLineId,
            ExceptionType exceptionType
    ) {
    }

    private record UpsertOutcome(
            MatchExceptionDto dto,
            Map<String, Object> beforeData,
            boolean mutated
    ) {
    }
}