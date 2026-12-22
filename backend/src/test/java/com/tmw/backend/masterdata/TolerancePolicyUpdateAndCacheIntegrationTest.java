package com.tmw.backend.masterdata;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.tmw.backend.identity.domain.AppUser;
import com.tmw.backend.identity.domain.Role;
import com.tmw.backend.identity.security.JwtTokenProvider;
import com.tmw.backend.masterdata.api.ToleranceEvaluation;
import com.tmw.backend.masterdata.config.PolicyCacheConfig;
import com.tmw.backend.masterdata.service.ToleranceEvaluationService;
import com.tmw.backend.masterdata.service.TolerancePolicyCatalog;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("test")
class TolerancePolicyUpdateAndCacheIntegrationTest {

    private static final UUID DEFAULT_POLICY_ID = UUID.fromString("22222222-2222-4222-8222-000000000001");
    private static final UUID UNKNOWN_SUPPLIER_ID = UUID.fromString("99999999-9999-4999-8999-000000000099");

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
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private TolerancePolicyCatalog policyCatalog;

    @Autowired
    private ToleranceEvaluationService evaluationService;

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String adminToken;
    
    @BeforeEach
    void setUp() {
        AppUser user = AppUser.builder()
                .username("admin_be2")
                .passwordHash("unused-test-hash")
                .roles(Set.of(Role.ADMIN))
                .build();
        ReflectionTestUtils.setField(
                user,
                "id",
                UUID.fromString("11111111-1111-1111-1111-000000000022")
        );
        adminToken = "Bearer " + jwtTokenProvider.generateToken(user);
        jdbcTemplate.update("""
                INSERT INTO tolerance_policy (
                    id, name, supplier_id, item_category, min_amount, max_amount,
                    qty_tolerance_pct, price_tolerance_pct, amount_tolerance_abs,
                    require_grn, is_default, is_active, version, created_at, updated_at
                )
                VALUES (
                    ?, 'Chính sách 3-Way mặc định (test)', NULL, NULL, NULL, NULL,
                    2.0000, 1.5000, 10000.0000,
                    TRUE, TRUE, TRUE, 0, NOW(), NOW()
                )
                ON CONFLICT (id) DO NOTHING
                """, DEFAULT_POLICY_ID);

        Cache cache = cacheManager.getCache(PolicyCacheConfig.TOLERANCE_POLICIES);
        if (cache != null) {
            cache.clear();
        }
    }

    @Test
    @DisplayName("PUT /api/tolerance-policies/{policyId}: kiểm tra If-Match (428/412/200) và tự động evict Caffeine cache sau commit")
    void updatePolicy_enforcesIfMatchAndEvictsCaffeineCache() throws Exception {
        // 1. Nạp cache ban đầu (mặc định qty_tolerance_pct = 2.0000)
        assertThat(policyCatalog.activePolicies()).isNotEmpty();
        Cache cache = cacheManager.getCache(PolicyCacheConfig.TOLERANCE_POLICIES);
        assertThat(cache).isNotNull();

        ToleranceEvaluation beforeEval = evaluationService.evaluate(
                UNKNOWN_SUPPLIER_ID,
                "GENERAL",
                new BigDecimal("1000000"),
                new BigDecimal("3.0000"), // vượt 2% -> false
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                true
        );
        assertThat(beforeEval.qtyWithinTolerance()).isFalse();

        // 2. Lấy ETag hiện tại của chính sách mặc định
        MvcResult getRes = mockMvc.perform(get("/api/tolerance-policies/{id}", DEFAULT_POLICY_ID)
                        .header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk())
                .andReturn();
        String currentETag = getRes.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(currentETag).isNotBlank();

        String updatePayload = """
                {
                  "name": "Chính sách dung sai mặc định (nới 5% số lượng)",
                  "qty_tolerance_pct": "5.0000",
                  "price_tolerance_pct": "1.0000",
                  "amount_tolerance_abs": "50000.0000",
                  "require_grn": true,
                  "is_default": true,
                  "is_active": true
                }
                """;

        // 3. Thiếu If-Match -> 428 PRECONDITION_REQUIRED
        mockMvc.perform(put("/api/tolerance-policies/{id}", DEFAULT_POLICY_ID)
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.code").value("PRECONDITION_REQUIRED"));

        // 4. Sai version trong If-Match -> 412 VERSION_CONFLICT
        mockMvc.perform(put("/api/tolerance-policies/{id}", DEFAULT_POLICY_ID)
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .header(HttpHeaders.IF_MATCH, "\"999\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        // 5. Đúng If-Match -> 200 OK, tăng ETag và xóa cache
        int prevVersion = Integer.parseInt(currentETag.replace("\"", ""));
        String expectedNextETag = "\"" + (prevVersion + 1) + "\"";

        mockMvc.perform(put("/api/tolerance-policies/{id}", DEFAULT_POLICY_ID)
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .header(HttpHeaders.IF_MATCH, currentETag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, expectedNextETag))
                .andExpect(jsonPath("$.qty_tolerance_pct").value("5.0000"));

        // 6. Đánh giá lại cùng mức lệch 3.0000% -> cache đã nạp lại ngưỡng 5% nên trả true
        ToleranceEvaluation afterEval = evaluationService.evaluate(
                UNKNOWN_SUPPLIER_ID,
                "GENERAL",
                new BigDecimal("1000000"),
                new BigDecimal("3.0000"),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                true
        );
        assertThat(afterEval.qtyWithinTolerance()).isTrue();
    }
}