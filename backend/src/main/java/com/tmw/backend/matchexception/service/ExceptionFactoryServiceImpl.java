package com.tmw.backend.matchexception.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.audit.aop.AuditSnapshotMapper;
import com.tmw.backend.audit.api.AuditContextHolder;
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
    private final AuditSnapshotMapper auditSnapshotMapper;

    public ExceptionFactoryServiceImpl(MatchExceptionRepository exceptionRepository) {
        this(exceptionRepository, null);
    }

    @Autowired
    public ExceptionFactoryServiceImpl(
            MatchExceptionRepository exceptionRepository,
            AuditSnapshotMapper auditSnapshotMapper
    ) {
        this.exceptionRepository = exceptionRepository;
        this.auditSnapshotMapper = auditSnapshotMapper;
    }

    @Override
    @Transactional
    @Audited(action = "UPSERT_OPEN_EXCEPTION", entityType = "MATCH_EXCEPTION")
    public MatchExceptionDto createOrGetOpen(CreateMatchExceptionCommand command) {
        if (command == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "CreateMatchExceptionCommand không được null");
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
            if (auditSnapshotMapper != null) {
                AuditContextHolder.setManualBeforeSnapshot(auditSnapshotMapper.toSnapshotMap(current.toDto()));
            }
            current.refreshOpenContext(command.matchId(), command.message(), normalizedDetails);
            MatchException updated = exceptionRepository.saveAndFlush(current);
            return updated.toDto();
        }

        MatchException created = new MatchException(
                command.invoiceId(),
                command.invoiceLineId(),
                command.poLineId(),
                command.matchId(),
                command.exceptionType(),
                command.message(),
                normalizedDetails
        );

        try {
            MatchException saved = exceptionRepository.saveAndFlush(created);
            return saved.toDto();
        } catch (DataIntegrityViolationException ex) {
            log.debug("Phát hiện chèn đồng thời ngoại lệ OPEN cùng khóa tự nhiên, truy xuất bản ghi hiện có");
            return exceptionRepository.findOpenByNaturalKey(
                            command.invoiceId(),
                            command.invoiceLineId(),
                            command.poLineId(),
                            command.exceptionType()
                    )
                    .map(MatchException::toDto)
                    .orElseThrow(() -> ex);
        }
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
        for (CreateMatchExceptionCommand command : deduplicated.values()) {
            results.add(createOrGetOpen(command));
        }
        return List.copyOf(results);
    }

    @Override
    @Transactional

    public int autoCloseOpenExceptions(UUID invoiceId, UUID actorId, String reason) {
        if (invoiceId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "invoiceId không được để trống");
        }
        UUID effectiveActorId = (actorId != null) ? actorId : SYSTEM_ACTOR_ID;
        String effectiveReason = (reason == null || reason.isBlank())
                ? "Tự động đóng ngoại lệ sau khi đối chiếu lại thành công"
                : reason.trim();

        List<MatchException> openExceptions = exceptionRepository
                .findAllByInvoiceIdAndStatus(invoiceId, ExceptionStatus.OPEN);

        if (openExceptions.isEmpty()) {
            return 0;
        }

        for (MatchException ex : openExceptions) {
            ex.waive(effectiveActorId, effectiveReason);
        }
        exceptionRepository.saveAllAndFlush(openExceptions);
        return openExceptions.size();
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

        for (MatchException ex : openExceptions) {
            ex.dismiss(SYSTEM_ACTOR_ID, effectiveReason);
        }
        exceptionRepository.saveAllAndFlush(openExceptions);
        return openExceptions.size();
    }

    private Map<String, Object> normalizeDetails(ExceptionType type, Map<String, Object> rawDetails) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (rawDetails != null) {
            result.putAll(rawDetails);
        }

        result.putIfAbsent("expected", null);
        result.putIfAbsent("actual", null);
        result.putIfAbsent("suggested_action", defaultSuggestedAction(type));
        return result;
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
}