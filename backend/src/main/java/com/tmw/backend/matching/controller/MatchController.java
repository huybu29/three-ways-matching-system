package com.tmw.backend.matching.controller;

import java.util.UUID;

import org.springframework.http.HttpStatus;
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
import com.tmw.backend.common.pagination.CursorResponse;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.matching.dto.CancelMatchRequest;
import com.tmw.backend.matching.dto.ManualMatchRequest;
import com.tmw.backend.matching.dto.MatchProposalResponse;
import com.tmw.backend.matching.service.ManualMatchService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * REST Controller owned by BE-6 for Phase 3 Manual Matching & Cancel APIs:
 * - POST /api/matches
 * - GET /api/matches
 * - GET /api/matches/{matchId}
 * - POST /api/matches/{matchId}/cancel
 */
@RestController
@RequestMapping("/api/matches")
@RequiredArgsConstructor
public class MatchController {

    private final ManualMatchService manualMatchService;

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER')")
    public ResponseEntity<MatchProposalResponse> createManualMatch(
            @Valid @RequestBody ManualMatchRequest request
    ) {
        MatchProposalResponse created = manualMatchService.createManualMatch(request);
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(HttpStatus.CREATED);
        if (created.toEtag() != null) {
            builder.eTag(created.toEtag());
        }
        return builder.body(created);
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER', 'APPROVER', 'POSTER', 'AUDITOR')")
    public CursorResponse<MatchProposalResponse> list(
            @RequestParam(required = false) MatchStatus status,
            @RequestParam(name = "invoice_id", required = false) UUID invoiceId,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor
    ) {
        return manualMatchService.list(status, invoiceId, limit, cursor);
    }

    @GetMapping("/{matchId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER', 'APPROVER', 'POSTER', 'AUDITOR')")
    public ResponseEntity<MatchProposalResponse> get(@PathVariable UUID matchId) {
        MatchProposalResponse found = manualMatchService.getById(matchId);
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok();
        if (found.toEtag() != null) {
            builder.eTag(found.toEtag());
        }
        return builder.body(found);
    }

    @PostMapping("/{matchId}/cancel")
    @RequireIfMatch
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER', 'APPROVER')")
    public ResponseEntity<MatchProposalResponse> cancel(
            @PathVariable UUID matchId,
            @Valid @RequestBody(required = false) CancelMatchRequest request
    ) {
        MatchProposalResponse cancelled = manualMatchService.cancelMatch(matchId, request);
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok();
        if (cancelled.toEtag() != null) {
            builder.eTag(cancelled.toEtag());
        }
        return builder.body(cancelled);
    }
}

