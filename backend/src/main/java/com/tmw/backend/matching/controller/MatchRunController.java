package com.tmw.backend.matching.controller;

import com.tmw.backend.matching.dto.MatchRunRequest;
import org.springframework.web.bind.annotation.RequestBody;
import jakarta.validation.Valid;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.matching.dto.MatchRunResponse;
import com.tmw.backend.matching.service.MatchRunService;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/invoices/{invoiceId}/match-runs")
@RequiredArgsConstructor
public class MatchRunController {

    private final MatchRunService matchRunService;

    @PostMapping
    @PreAuthorize("hasRole('MATCHER')")
    public ResponseEntity<MatchRunResponse> runAutoMatch(
            @PathVariable UUID invoiceId,
            @Valid @RequestBody(required = false) MatchRunRequest request
    ) {
        UUID actorId = resolveCurrentActorId();
        MatchRunResponse response = matchRunService.runAutoMatch(
                invoiceId, actorId, request != null ? request : MatchRunRequest.AUTOMATIC
        );

        ResponseEntity.BodyBuilder builder = ResponseEntity.status(HttpStatus.CREATED);
        if (response.toEtag() != null) {
            builder.eTag(response.toEtag());
        }
        return builder.body(response);
    }

    // Thay bằng helper SecurityUtils / CurrentUser sẵn có trong repo nếu Authentication.getName() không phải UUID
    private static UUID resolveCurrentActorId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user && user.id() != null) {
            return user.id();
        }
        throw new BusinessException(ErrorCode.UNAUTHORIZED, "Không xác định được người dùng hiện tại");
    }
}