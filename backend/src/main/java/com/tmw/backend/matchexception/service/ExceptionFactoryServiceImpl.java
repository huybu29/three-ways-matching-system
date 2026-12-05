package com.tmw.backend.matchexception.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.audit.api.Audited;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.matchexception.api.CreateMatchExceptionCommand;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matchexception.entity.MatchException;
import com.tmw.backend.matchexception.repository.MatchExceptionRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class ExceptionFactoryServiceImpl implements ExceptionFactoryService {

    private final MatchExceptionRepository exceptionRepository;

    @Override
    @Transactional
    @Audited(action = "UPSERT_OPEN_EXCEPTION", entityType = "MATCH_EXCEPTION")
    public MatchExceptionDto createOrGetOpen(CreateMatchExceptionCommand command) {
        if (command == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "CreateMatchExceptionCommand không được null");
        }

        Optional<MatchException> existingOpen = exceptionRepository.findOpenByNaturalKey(
                command.invoiceId(),
                command.invoiceLineId(),
                command.poLineId(),
                command.exceptionType()
        );

        if (existingOpen.isPresent()) {
            MatchException current = existingOpen.get();
            current.refreshOpenContext(command.matchId(), command.message(), command.details());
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
                command.details()
        );

        try {
            MatchException saved = exceptionRepository.saveAndFlush(created);
            return saved.toDto();
        } catch (DataIntegrityViolationException ex) {
            // Xử lý race condition nếu một transaction song song vừa chèn cùng khóa tự nhiên OPEN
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
        List<MatchExceptionDto> results = new ArrayList<>(commands.size());
        for (CreateMatchExceptionCommand command : commands) {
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
        if (actorId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "actorId không được để trống");
        }
        String effectiveReason = (reason == null || reason.isBlank())
                ? "Tự động đóng ngoại lệ sau khi đối chiếu lại thành công"
                : reason.trim();

        List<MatchException> openExceptions = exceptionRepository
                .findAllByInvoiceIdAndStatus(invoiceId, ExceptionStatus.OPEN);

        if (openExceptions.isEmpty()) {
            return 0;
        }

        for (MatchException ex : openExceptions) {
            ex.resolve(actorId, effectiveReason);
        }
        exceptionRepository.saveAllAndFlush(openExceptions);
        return openExceptions.size();
    }
}