package com.tmw.backend.matchexception.controller;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.tmw.backend.common.etag.RequireIfMatch;
import com.tmw.backend.identity.api.CurrentUser;
import com.tmw.backend.matchexception.api.CursorPageResponse;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matchexception.service.ExceptionQueryService;
import com.tmw.backend.matchexception.service.ExceptionResolutionServiceImpl;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/exceptions")
@RequiredArgsConstructor
public class ExceptionController {

    private final ExceptionQueryService exceptionQueryService;
    private final ExceptionResolutionServiceImpl exceptionResolutionService;
    private final CurrentUser currentUser;

    public record ResolveExceptionRequest(
            @NotNull ExceptionResolutionServiceImpl.ResolutionAction action,
            String comment
    ) {}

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

    @PostMapping("/{exceptionId}/resolve")
    @RequireIfMatch
    @PreAuthorize("hasAnyRole('MATCHER', 'APPROVER')")
    public ResponseEntity<MatchExceptionDto> resolveException(
            @PathVariable UUID exceptionId,
            @Valid @RequestBody ResolveExceptionRequest request
    ) {
        MatchExceptionDto updated = exceptionResolutionService.resolve(
                exceptionId,
                request.action(),
                request.comment(),
                currentUser.actorId()
        );
        return ResponseEntity.ok()
                .eTag("\"" + updated.version() + "\"")
                .body(updated);
    }
}