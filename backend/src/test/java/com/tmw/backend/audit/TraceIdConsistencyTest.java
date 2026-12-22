package com.tmw.backend.audit;

import com.tmw.backend.audit.api.AuditContext;
import com.tmw.backend.audit.api.AuditContextHolder;
import com.tmw.backend.audit.web.AuditRequestContextFilter;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.common.error.GlobalExceptionHandler;
import com.tmw.backend.common.filter.TraceIdFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TraceIdConsistencyTest {

    private MockMvc mockMvc;
    private final AtomicReference<String> capturedAuditRequestId = new AtomicReference<>();
    private final AtomicReference<String> capturedMdcTraceId = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        capturedAuditRequestId.set(null);
        capturedMdcTraceId.set(null);
        this.mockMvc = MockMvcBuilders
                .standaloneSetup(new DummyTraceController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceIdFilter(), new AuditRequestContextFilter(() -> "ANONYMOUS"))
                .build();
    }

    @Test
    void shouldPropagateProvidedTraceIdAcrossMdcErrorResponseAndAuditContext() throws Exception {
        String customTraceId = "trace-e2e-audit-2026-001";

        mockMvc.perform(get("/test/trace-error").header("X-Trace-Id", customTraceId))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(header().string("X-Trace-Id", customTraceId))
                .andExpect(header().string("X-Request-Id", customTraceId))
                .andExpect(jsonPath("$.trace_id").value(customTraceId));

        assertEquals(customTraceId, capturedMdcTraceId.get());
        assertEquals(customTraceId, capturedAuditRequestId.get());
    }

    @Test
    void shouldGenerateConsistentTraceIdAcrossMdcErrorResponseAndAuditContextWhenMissingHeader() throws Exception {
        MvcResult result = mockMvc.perform(get("/test/trace-error"))
                .andExpect(status().isUnprocessableEntity())
                .andReturn();

        String responseTraceId = result.getResponse().getHeader("X-Trace-Id");
        assertNotNull(responseTraceId);
        assertEquals(responseTraceId, result.getResponse().getHeader("X-Request-Id"));
        assertEquals(responseTraceId, capturedMdcTraceId.get());
        assertEquals(responseTraceId, capturedAuditRequestId.get());
    }

    @RestController
    class DummyTraceController {

        @GetMapping("/test/trace-error")
        void failWithAuditContext() {
            capturedMdcTraceId.set(MDC.get("traceId"));
            AuditContext ctx = AuditContextHolder.getContextOrFallback();
            capturedAuditRequestId.set(ctx.requestId());
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Test trace_id consistency");
        }
    }
}