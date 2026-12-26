package com.tmw.backend.approval.controller;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.tmw.backend.approval.api.ApprovalDecisionCommand;
import com.tmw.backend.approval.api.ApprovalService;
import com.tmw.backend.common.etag.RequireIfMatch;
import com.tmw.backend.identity.api.CurrentUser;
import com.tmw.backend.matching.api.MatchProposal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/matches")
@RequiredArgsConstructor
public class MatchApprovalController {

    private final ApprovalService approvalService;
    private final CurrentUser currentUser;

    public record ApproveMatchRequest(String reason, String comment) {
        public String effectiveReason() {
            if (reason != null && !reason.isBlank()) {
                return reason;
            }
            return comment;
        }
    }
    public record RejectMatchRequest(@NotBlank(message = "Bắt buộc nhập lý do từ chối") String reason) {}

    @PostMapping("/{matchId}/approve")
    @RequireIfMatch
    @PreAuthorize("hasRole('APPROVER')")
    public ResponseEntity<MatchProposal> approve(
            @PathVariable UUID matchId,
            @RequestBody(required = false) ApproveMatchRequest request
    ) {
        MatchProposal updated = approvalService.approveMatch(
                new ApprovalDecisionCommand(
                        matchId,
                        currentUser.actorId(),
                        request != null ? request.effectiveReason() : null
                )
        );
        return ResponseEntity.ok()
                .eTag("\"" + updated.version() + "\"")
                .body(updated);
    }

    @PostMapping("/{matchId}/reject")
    @RequireIfMatch
    @PreAuthorize("hasRole('APPROVER')")
    public ResponseEntity<MatchProposal> reject(
            @PathVariable UUID matchId,
            @Valid @RequestBody RejectMatchRequest request
    ) {
        MatchProposal updated = approvalService.rejectMatch(
                new ApprovalDecisionCommand(matchId, currentUser.actorId(), request.reason())
        );
        return ResponseEntity.ok()
                .eTag("\"" + updated.version() + "\"")
                .body(updated);
    }
}