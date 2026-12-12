package com.tmw.backend.matchexception.service;

import com.tmw.backend.matchexception.api.CursorPageResponse;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;

public interface ExceptionQueryService {

    CursorPageResponse<MatchExceptionDto> listExceptions(
            ExceptionStatus status,
            ExceptionType type,
            String cursor,
            Integer limit
    );
}