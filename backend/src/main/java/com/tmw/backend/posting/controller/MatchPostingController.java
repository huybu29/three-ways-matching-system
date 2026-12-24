package com.tmw.backend.posting.controller;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tmw.backend.common.etag.RequireIfMatch;
import com.tmw.backend.identity.api.CurrentUser;
import com.tmw.backend.posting.api.PostMatchCommand;
import com.tmw.backend.posting.dto.PostingResultResponse;
import com.tmw.backend.posting.service.PostingServiceImpl;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/matches")
@RequiredArgsConstructor
public class MatchPostingController {

    private final PostingServiceImpl postingServiceImpl;
    private final CurrentUser currentUser;

    public record PostMatchRequest(
            @JsonProperty("posting_date") LocalDate postingDate,
            String description
    ) {}

    @PostMapping("/{matchId}/post")
    @RequireIfMatch
    @PreAuthorize("hasAnyRole('POSTER', 'ACCOUNTANT')")
    public ResponseEntity<PostingResultResponse> post(
            @PathVariable UUID matchId,
            @RequestBody(required = false) PostMatchRequest request
    ) {
        PostingResultResponse response = postingServiceImpl.postMatchWithResponse(
                new PostMatchCommand(
                        matchId,
                        currentUser.actorId(),
                        request != null ? request.postingDate() : null,
                        request != null ? request.description() : null
                )
        );

        ResponseEntity.BodyBuilder builder = ResponseEntity.ok();
        if (response.getMatch() != null && response.getMatch().version() != null) {
            builder.eTag("\"" + response.getMatch().version() + "\"");
        }
        return builder.body(response);
    }
}