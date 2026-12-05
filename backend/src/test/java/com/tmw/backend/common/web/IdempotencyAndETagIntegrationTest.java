package com.tmw.backend.common.web;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tmw.backend.common.etag.IfMatchContext;
import com.tmw.backend.common.etag.RequireIfMatch;
import com.tmw.backend.common.etag.VersionedResource;
import com.tmw.backend.identity.domain.AppUser;
import com.tmw.backend.identity.domain.Role;
import com.tmw.backend.identity.security.JwtTokenProvider;
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("test")
@Import(IdempotencyAndETagIntegrationTest.ProbeEndpointConfig.class)
class IdempotencyAndETagIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void registerPgProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    private String bearerToken;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM idempotency_key");
        ProbeEndpointConfig.ProbeController.RESET();
        AppUser testUser = AppUser.builder()
                .username("be1_tester")
                .passwordHash("unused-test-hash")
                .roles(Set.of(Role.MATCHER))
                .build();
        ReflectionTestUtils.setField(
                testUser,
                "id",
                UUID.fromString("11111111-1111-1111-1111-111111111111")
        );
        bearerToken = "Bearer " + jwtTokenProvider.generateToken(testUser);
    }

    @Test
    @DisplayName("Idempotency: cùng key + cùng payload -> phát lại phản hồi cũ và không thực thi lại nghiệp vụ")
    void idempotency_sameKeySamePayload_replaysCachedResponse() throws Exception {
        String key = "idem-" + UUID.randomUUID();
        String payload = """
                {"name":"Invoice-001"}
                """;

        MvcResult first = mockMvc.perform(post("/test-probe/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearerToken)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andReturn();

        MvcResult second = mockMvc.perform(post("/test-probe/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearerToken)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andExpect(header().string("X-Idempotency-Replayed", "true"))
                .andReturn();

        assertThat(second.getResponse().getContentAsString())
                .isEqualTo(first.getResponse().getContentAsString());
        assertThat(ProbeEndpointConfig.ProbeController.EXECUTION_COUNT.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Idempotency: cùng key + khác payload -> trả 409 IDEMPOTENCY_KEY_REUSED")
    void idempotency_sameKeyDifferentPayload_returns409Reused() throws Exception {
        String key = "idem-" + UUID.randomUUID();

        mockMvc.perform(post("/test-probe/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearerToken)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Invoice-001"}
                                """))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/test-probe/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearerToken)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Invoice-002-DIFFERENT"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        assertThat(ProbeEndpointConfig.ProbeController.EXECUTION_COUNT.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Idempotency Concurrency: 10 luồng gửi đồng thời cùng 1 key -> chỉ 1 luồng thực thi, 9 luồng còn lại nhận 201 replay hoặc 409 Retry-After")
    void idempotency_concurrentRequestsWithSameKey_executesOnlyOnce() throws Exception {
        int threads = 10;
        String sharedKey = "concurrent-idem-" + UUID.randomUUID();
        String payload = """
                {"name":"Concurrent-Order","delayMs":150}
                """;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            Callable<MvcResult> task = () -> {
                ready.countDown();
                start.await();
                return mockMvc.perform(post("/test-probe/orders")
                                .header(HttpHeaders.AUTHORIZATION, bearerToken)
                                .header("Idempotency-Key", sharedKey)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload))
                        .andReturn();
            };
            futures.add(pool.submit(task));
        }

        ready.await();
        start.countDown();

        int createdCount = 0;
        int inProgressConflictCount = 0;
        String createdBody = null;

        for (Future<MvcResult> future : futures) {
            MvcResult res = future.get();
            int status = res.getResponse().getStatus();
            if (status == HttpStatus.CREATED.value()) {
                createdCount++;
                String body = res.getResponse().getContentAsString();
                if (createdBody == null) {
                    createdBody = body;
                } else {
                    assertThat(body).isEqualTo(createdBody);
                }
            } else if (status == HttpStatus.CONFLICT.value()) {
                inProgressConflictCount++;
                assertThat(res.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).isEqualTo("2");
                JsonNode errNode = objectMapper.readTree(res.getResponse().getContentAsString());
                assertThat(errNode.get("code").asText()).isEqualTo("IDEMPOTENCY_IN_PROGRESS");
            } else {
                throw new AssertionError("Unexpected HTTP status in concurrency test: " + status);
            }
        }
        pool.shutdown();

        // Nghiệp vụ thực tế chỉ chạy đúng 1 lần duy nhất
        assertThat(ProbeEndpointConfig.ProbeController.EXECUTION_COUNT.get()).isEqualTo(1);
        assertThat(createdCount).isGreaterThanOrEqualTo(1);
        assertThat(createdCount + inProgressConflictCount).isEqualTo(threads);
    }

    @Test
    @DisplayName("ETag & @RequireIfMatch: thiếu header -> 428, lệch version -> 412, đúng version -> 200 và tăng ETag")
    void etagAndIfMatch_enforcesPreconditionAndOptimisticLock() throws Exception {
        // 1. GET lấy ETag ban đầu ("0")
        MvcResult getRes = mockMvc.perform(get("/test-probe/items/1")
                        .header(HttpHeaders.AUTHORIZATION, bearerToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andReturn();

        String initialETag = getRes.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(initialETag).isEqualTo("\"0\"");

        // 2. PUT thiếu header If-Match -> 428 PRECONDITION_REQUIRED
        mockMvc.perform(put("/test-probe/items/1")
                        .header(HttpHeaders.AUTHORIZATION, bearerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Updated"}
                                """))
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.code").value("PRECONDITION_REQUIRED"));

        // 3. PUT với If-Match sai version ("99") -> 412 VERSION_CONFLICT
        mockMvc.perform(put("/test-probe/items/1")
                        .header(HttpHeaders.AUTHORIZATION, bearerToken)
                        .header(HttpHeaders.IF_MATCH, "\"99\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Updated"}
                                """))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        // 4. PUT với If-Match khớp ("0") -> 200 OK và ETag mới là "1"
        mockMvc.perform(put("/test-probe/items/1")
                        .header(HttpHeaders.AUTHORIZATION, bearerToken)
                        .header(HttpHeaders.IF_MATCH, initialETag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Updated"}
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(jsonPath("$.version").value(1));
    }

    @TestConfiguration
    static class ProbeEndpointConfig {
        @RestController
        @RequestMapping("/test-probe")
        static class ProbeController {
            static final AtomicInteger EXECUTION_COUNT = new AtomicInteger(0);
            static final AtomicLong CURRENT_VERSION = new AtomicLong(0);

            static void RESET() {
                EXECUTION_COUNT.set(0);
                CURRENT_VERSION.set(0);
            }

            record ProbeRequest(String name, Integer delayMs) {}

            record ProbeResource(UUID id, String name, Long version) implements VersionedResource {
                @Override
                public Long getVersion() {
                    return version;
                }
            }

            @PostMapping("/orders")
            public ResponseEntity<ProbeResource> createOrder(@RequestBody ProbeRequest req) throws InterruptedException {
                if (req.delayMs() != null && req.delayMs() > 0) {
                    Thread.sleep(req.delayMs());
                }
                int count = EXECUTION_COUNT.incrementAndGet();
                ProbeResource body = new ProbeResource(
                        UUID.nameUUIDFromBytes(("order-" + count).getBytes()),
                        req.name(),
                        0L
                );
                return ResponseEntity.status(HttpStatus.CREATED).body(body);
            }

            @GetMapping("/items/{id}")
            public ResponseEntity<ProbeResource> getItem(@PathVariable String id) {
                return ResponseEntity.ok(new ProbeResource(
                        UUID.fromString("22222222-2222-2222-2222-222222222222"),
                        "Item-" + id,
                        CURRENT_VERSION.get()
                ));
            }

            @PutMapping("/items/{id}")
            @RequireIfMatch
            public ResponseEntity<ProbeResource> updateItem(
                    @PathVariable String id,
                    @RequestBody ProbeRequest req
            ) {
                long actual = CURRENT_VERSION.get();
                IfMatchContext.verifyVersion(actual);
                long next = CURRENT_VERSION.incrementAndGet();
                return ResponseEntity.ok(new ProbeResource(
                        UUID.fromString("22222222-2222-2222-2222-222222222222"),
                        req.name(),
                        next
                ));
            }
        }
    }
}