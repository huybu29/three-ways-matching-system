package com.tmw.backend.matchexception.service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.matchexception.api.CursorPageResponse;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matchexception.entity.MatchException;
import com.tmw.backend.matchexception.repository.MatchExceptionRepository;

@Service
@Transactional(readOnly = true)
public class ExceptionQueryServiceImpl implements ExceptionQueryService {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final MatchExceptionRepository exceptionRepository;

    public ExceptionQueryServiceImpl(MatchExceptionRepository exceptionRepository) {
        this.exceptionRepository = exceptionRepository;
    }

    @Override
    public CursorPageResponse<MatchExceptionDto> listExceptions(
            ExceptionStatus status,
            ExceptionType type,
            String cursor,
            Integer limit
    ) {
        int pageSize = normalizeLimit(limit);
        DecodedCursor decodedCursor = decodeCursor(cursor);

        Instant cursorCreatedAt = decodedCursor != null ? decodedCursor.createdAt() : null;
        UUID cursorId = decodedCursor != null ? decodedCursor.id() : null;

        PageRequest pageable = PageRequest.of(0, pageSize + 1);
        List<MatchException> rows;
        if (status == ExceptionStatus.OPEN) {
            rows = (decodedCursor == null)
                    ? exceptionRepository.findOpenFirstPage(type, pageable)
                    : exceptionRepository.findOpenAfterCursor(type, decodedCursor.createdAt(), decodedCursor.id(), pageable);
        } else {
            rows = (decodedCursor == null)
                    ? exceptionRepository.findFirstPageByFilters(status, type, pageable)
                    : exceptionRepository.findAfterCursorByFilters(status, type, decodedCursor.createdAt(), decodedCursor.id(), pageable);
        }

        boolean hasNext = rows.size() > pageSize;
        List<MatchException> pageItems = hasNext ? rows.subList(0, pageSize) : rows;

        String nextCursor = null;
        if (hasNext && !pageItems.isEmpty()) {
            MatchException lastItem = pageItems.get(pageItems.size() - 1);
            nextCursor = encodeCursor(lastItem.getCreatedAt(), lastItem.getId());
        }

        List<MatchExceptionDto> dtos = pageItems.stream()
                .map(MatchException::toDto)
                .toList();

        return CursorPageResponse.of(dtos, nextCursor, hasNext);
    }

    private int normalizeLimit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "limit phải nằm trong khoảng từ 1 đến " + MAX_LIMIT
            );
        }
        return limit;
    }

    private String encodeCursor(Instant createdAt, UUID id) {
        if (createdAt == null || id == null) {
            return null;
        }
        String raw = createdAt.toString() + "|" + id;
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private DecodedCursor decodeCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            byte[] decodedBytes = Base64.getUrlDecoder().decode(cursor);
            String raw = new String(decodedBytes, StandardCharsets.UTF_8);
            int separatorIndex = raw.lastIndexOf('|');
            if (separatorIndex <= 0 || separatorIndex == raw.length() - 1) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "cursor không hợp lệ");
            }
            Instant createdAt = Instant.parse(raw.substring(0, separatorIndex));
            UUID id = UUID.fromString(raw.substring(separatorIndex + 1));
            return new DecodedCursor(createdAt, id);
        } catch (IllegalArgumentException | DateTimeParseException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "cursor không hợp lệ");
        }
    }

    private MatchExceptionDto toDto(MatchException entity) {
        // TODO: map đúng các field hiện có trong MatchExceptionDto của dự án
        throw new UnsupportedOperationException("Cập nhật mapping MatchException -> MatchExceptionDto theo record/class hiện có");
    }

    private record DecodedCursor(Instant createdAt, UUID id) {}
}