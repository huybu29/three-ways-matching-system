package com.tmw.backend.matchexception.controller;

import com.tmw.backend.matchexception.api.CursorPageResponse;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matchexception.service.ExceptionQueryService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/exceptions")
public class ExceptionController {

    private final ExceptionQueryService exceptionQueryService;

    public ExceptionController(ExceptionQueryService exceptionQueryService) {
        this.exceptionQueryService = exceptionQueryService;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER', 'APPROVER', 'POSTER', 'AUDITOR')")
    public ResponseEntity<CursorPageResponse<MatchExceptionDto>> listExceptions(
            @RequestParam(required = false) ExceptionStatus status,
            @RequestParam(required = false) ExceptionType type,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit
    ) {
        CursorPageResponse<MatchExceptionDto> response =
                exceptionQueryService.listExceptions(status, type, cursor, limit);
        return ResponseEntity.ok(response);
    }
}