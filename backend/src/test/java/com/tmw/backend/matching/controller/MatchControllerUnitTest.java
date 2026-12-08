package com.tmw.backend.matching.controller;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.Mock;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.tmw.backend.allocation.api.CapacitySnapshot;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.GlobalExceptionHandler;
import com.tmw.backend.common.etag.ETagResponseAdvice;
import com.tmw.backend.common.etag.IfMatchInterceptor;
import com.tmw.backend.common.etag.RequireIfMatch;
import com.tmw.backend.common.pagination.CursorResponse;
import com.tmw.backend.common.pagination.PageMeta;
import com.tmw.backend.matching.api.AllocationState;
import com.tmw.backend.matching.api.MatchSource;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.matching.dto.CancelMatchRequest;
import com.tmw.backend.matching.dto.ManualMatchRequest;
import com.tmw.backend.matching.dto.MatchProposalResponse;
import com.tmw.backend.matching.service.ManualMatchService;

@ExtendWith(MockitoExtension.class)
class MatchControllerUnitTest {

    @Mock
    private ManualMatchService manualMatchService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new MatchController(manualMatchService))
                .setControllerAdvice(new GlobalExceptionHandler(), new ETagResponseAdvice())
                .addInterceptors(new IfMatchInterceptor())
                .build();
    }

    @Test
    void shouldReturn201WithETagOnManualMatchCreate() throws Exception {
        UUID matchId = UUID.randomUUID();
        UUID invoiceId = UUID.randomUUID();
        UUID invLineId = UUID.randomUUID();
        UUID poLineId = UUID.randomUUID();

        MatchProposalResponse response = sampleResponse(matchId, invoiceId, MatchStatus.PROPOSED, AllocationState.RESERVED, 0L);
        when(manualMatchService.createManualMatch(any(ManualMatchRequest.class))).thenReturn(response);

        String payload = """
                {
                  "invoice_id": "%s",
                  "allocations": [
                    {
                      "invoice_line_id": "%s",
                      "po_line_id": "%s",
                      "qty": "5.0000",
                      "amount": "500000.0000"
                    }
                  ]
                }
                """.formatted(invoiceId, invLineId, poLineId);

        mockMvc.perform(post("/api/matches")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andExpect(jsonPath("$.id").value(matchId.toString()))
                .andExpect(jsonPath("$.source").value("MANUAL"))
                .andExpect(jsonPath("$.status").value("PROPOSED"));
    }

    @Test
    void shouldReturn409ProblemJsonWithCapacitySnapshotWhenCapacityExceeded() throws Exception {
        UUID invoiceId = UUID.randomUUID();
        UUID invLineId = UUID.randomUUID();
        UUID poLineId = UUID.randomUUID();

        CapacitySnapshot snapshot = new CapacitySnapshot(
                poLineId,
                new BigDecimal("10.0000"), new BigDecimal("8.0000"), new BigDecimal("1.0000"),
                new BigDecimal("10.0000"), new BigDecimal("1.0000"),
                new BigDecimal("1000000.0000"), new BigDecimal("800000.0000"), new BigDecimal("100000.0000"),
                new BigDecimal("1000000.0000"), new BigDecimal("100000.0000")
        );
        when(manualMatchService.createManualMatch(any(ManualMatchRequest.class)))
                .thenThrow(BusinessException.capacityExceeded("Vượt hạn mức PO line", snapshot));

        String payload = """
                {
                  "invoice_id": "%s",
                  "allocations": [
                    {
                      "invoice_line_id": "%s",
                      "po_line_id": "%s",
                      "qty": "5.0000"
                    }
                  ]
                }
                """.formatted(invoiceId, invLineId, poLineId);

        mockMvc.perform(post("/api/matches")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("ALLOCATION_CAPACITY_EXCEEDED"))
                .andExpect(jsonPath("$.capacity.poLineId").value(poLineId.toString()))
                .andExpect(jsonPath("$.capacity.remainingQty").value(1.0));
    }

    @Test
    void shouldReturnListAndDetailWithETag() throws Exception {
        UUID matchId = UUID.randomUUID();
        UUID invoiceId = UUID.randomUUID();
        MatchProposalResponse response = sampleResponse(matchId, invoiceId, MatchStatus.PROPOSED, AllocationState.RESERVED, 2L);

        when(manualMatchService.list(MatchStatus.PROPOSED, invoiceId, 20, null)).thenReturn(
                new CursorResponse<>(List.of(response), PageMeta.builder().limit(20).hasNext(false).build())
        );
        when(manualMatchService.getById(matchId)).thenReturn(response);

        mockMvc.perform(get("/api/matches")
                        .param("status", "PROPOSED")
                        .param("invoice_id", invoiceId.toString())
                        .param("limit", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(matchId.toString()));

        mockMvc.perform(get("/api/matches/{matchId}", matchId))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"2\""))
                .andExpect(jsonPath("$.id").value(matchId.toString()));
    }

    @Test
    void shouldEnforceIfMatchOnCancelEndpoint() throws Exception {
        UUID matchId = UUID.randomUUID();
        UUID invoiceId = UUID.randomUUID();
        MatchProposalResponse cancelled = sampleResponse(matchId, invoiceId, MatchStatus.CANCELLED, AllocationState.RELEASED, 1L);

        when(manualMatchService.cancelMatch(eq(matchId), any())).thenReturn(cancelled);

        // 1. Thiếu If-Match -> 428 PRECONDITION_REQUIRED
        mockMvc.perform(post("/api/matches/{matchId}/cancel", matchId))
                .andExpect(status().isPreconditionRequired())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("PRECONDITION_REQUIRED"));

        // 2. Sai cú pháp If-Match -> 412 VERSION_CONFLICT
        mockMvc.perform(post("/api/matches/{matchId}/cancel", matchId)
                        .header(HttpHeaders.IF_MATCH, "\"invalid\""))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        // 3. Hợp lệ If-Match: "0" -> 200 OK kèm ETag mới
        mockMvc.perform(post("/api/matches/{matchId}/cancel", matchId)
                        .header(HttpHeaders.IF_MATCH, "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"Hủy để đối chiếu lại\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.allocationState").value("RELEASED"));
    }

    @Test
    void shouldDeclarePreAuthorizeAndRequireIfMatchAnnotationsPerOpenApi() throws NoSuchMethodException {
        Method create = MatchController.class.getMethod("createManualMatch", ManualMatchRequest.class);
        assertThat(create.getAnnotation(PreAuthorize.class).value()).contains("MATCHER");

        Method list = MatchController.class.getMethod("list", MatchStatus.class, UUID.class, Integer.class, String.class);
        assertThat(list.getAnnotation(PreAuthorize.class).value()).contains("MATCHER", "APPROVER", "POSTER", "AUDITOR");

        Method get = MatchController.class.getMethod("get", UUID.class);
        assertThat(get.getAnnotation(PreAuthorize.class).value()).contains("MATCHER", "APPROVER", "POSTER", "AUDITOR");

        Method cancel = MatchController.class.getMethod("cancel", UUID.class, CancelMatchRequest.class);
        assertThat(cancel.getAnnotation(RequireIfMatch.class)).isNotNull();
        assertThat(cancel.getAnnotation(PreAuthorize.class).value()).contains("MATCHER", "APPROVER");
    }

    private static MatchProposalResponse sampleResponse(
            UUID matchId, UUID invoiceId, MatchStatus status, AllocationState allocationState, Long version
    ) {
        return new MatchProposalResponse(
                matchId, invoiceId, status, MatchSource.MANUAL, allocationState,
                BigDecimal.ONE, null, false, null, UUID.randomUUID(), null, null,
                1, 0, new BigDecimal("500000.0000"), version, List.of()
        );
    }
}
