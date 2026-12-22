package com.tmw.backend.common.error;

import java.sql.SQLException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.tmw.backend.common.filter.TraceIdFilter;

import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PessimisticLockException;

class LockExceptionHandlerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders
                .standaloneSetup(new DummyLockController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceIdFilter())
                .build();
    }

    @Test
    void shouldMapLockTimeoutExceptionTo409LockConflictWithRetryAfterAndTraceId() throws Exception {
        mockMvc.perform(get("/test/lock-timeout").header("X-Trace-Id", "trace-lock-timeout-001"))
                .andExpect(status().isConflict())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "2"))
                .andExpect(header().string("X-Trace-Id", "trace-lock-timeout-001"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("LOCK_CONFLICT"))
                .andExpect(jsonPath("$.trace_id").value("trace-lock-timeout-001"));
    }

    @Test
    void shouldMapQueryCanceled57014To503DatabaseTimeoutWithRetryAfter() throws Exception {
        mockMvc.perform(get("/test/statement-timeout").header("X-Trace-Id", "trace-timeout-57014"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "3"))
                .andExpect(header().string("X-Trace-Id", "trace-timeout-57014"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.code").value("DATABASE_TIMEOUT"))
                .andExpect(jsonPath("$.trace_id").value("trace-timeout-57014"));
    }

    @Test
    void shouldMapPessimisticLockExceptionTo409WithRetryAfter() throws Exception {
        mockMvc.perform(get("/test/pessimistic-lock").header("X-Trace-Id", "trace-pessimistic-002"))
                .andExpect(status().isConflict())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "2"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("LOCK_CONFLICT"))
                .andExpect(jsonPath("$.trace_id").value("trace-pessimistic-002"));
    }

    @Test
    void shouldMapCannotAcquireLockExceptionTo409WithRetryAfter() throws Exception {
        mockMvc.perform(get("/test/cannot-acquire-lock"))
                .andExpect(status().isConflict())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "2"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("LOCK_CONFLICT"))
                .andExpect(jsonPath("$.trace_id").isNotEmpty());
    }

    @Test
    void shouldMapDeadlock40P01To409DeadlockDetectedWithRetryAfter1() throws Exception {
        mockMvc.perform(get("/test/deadlock"))
                .andExpect(status().isConflict())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "1"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("DEADLOCK_DETECTED"));
    }

    @Test
    void shouldMapDeadlockWithoutSqlStateTo409LockConflictWithRetryAfter2() throws Exception {
        mockMvc.perform(get("/test/deadlock-no-sqlstate"))
                .andExpect(status().isConflict())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "2"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("LOCK_CONFLICT"));
    }

    @RestController
    static class DummyLockController {

        @GetMapping("/test/lock-timeout")
        void lockTimeout() {
            throw new LockTimeoutException(
                    "canceling statement due to lock timeout",
                    new SQLException("canceling statement due to lock timeout", "55P03")
            );
        }

        @GetMapping("/test/statement-timeout")
        void statementTimeout() {
            throw new CannotAcquireLockException(
                    "canceling statement due to statement timeout",
                    new SQLException("canceling statement due to statement timeout", "57014")
            );
        }

        @GetMapping("/test/pessimistic-lock")
        void pessimisticLock() {
            throw new PessimisticLockException("could not lock row");
        }

        @GetMapping("/test/cannot-acquire-lock")
        void cannotAcquireLock() {
            throw new CannotAcquireLockException("could not acquire lock");
        }

        @GetMapping("/test/deadlock")
        void deadlock() {
            throw new DeadlockLoserDataAccessException(
                    "deadlock detected",
                    new SQLException("deadlock detected", "40P01")
            );
        }

        @GetMapping("/test/deadlock-no-sqlstate")
        void deadlockWithoutSqlState() {
            throw new DeadlockLoserDataAccessException("deadlock detected", new RuntimeException());
        }
    }
}