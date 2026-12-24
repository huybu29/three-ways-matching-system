package com.tmw.backend.identity;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import org.yaml.snakeyaml.Yaml;

import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.identity.domain.Role;
import com.tmw.backend.testinfra.PostgresContainerBase;

@SpringBootTest
@AutoConfigureMockMvc
class OpenApiRoleMatrixIntegrationTest extends PostgresContainerBase {

    @Autowired
    private MockMvc mockMvc;

    @SuppressWarnings("unchecked")
    @Test
    void enforcesOpenApiXRolesMatrixForAllDocumentedOperations() throws Exception {
        Path openApiPath = Path.of("..", "docs", "openapi.yaml");
        if (!Files.exists(openApiPath)) {
            openApiPath = Path.of("docs", "openapi.yaml");
        }
        assertThat(openApiPath).exists();

        Map<String, Object> spec;
        try (InputStream in = Files.newInputStream(openApiPath)) {
            spec = new Yaml().load(in);
        }

        Map<String, Map<String, Object>> paths = (Map<String, Map<String, Object>>) spec.get("paths");
        Set<String> validAppRoles = Set.of(Role.values()).stream()
                .map(Enum::name)
                .collect(Collectors.toSet());

        SoftAssertions softly = new SoftAssertions();

        for (var pathEntry : paths.entrySet()) {
            String rawPath = pathEntry.getKey();
            String resolvedPath = "/api" + rawPath.replaceAll("\\{[^}]+}", UUID.randomUUID().toString());

            for (var methodEntry : pathEntry.getValue().entrySet()) {
                String method = methodEntry.getKey().toUpperCase(Locale.ROOT);
                if (!Set.of("GET", "POST", "PUT", "PATCH", "DELETE").contains(method)) {
                    continue;
                }
                Map<String, Object> op = (Map<String, Object>) methodEntry.getValue();
                List<String> xRolesRaw = (List<String>) op.get("x-roles");
                if (xRolesRaw == null || xRolesRaw.isEmpty()) {
                    continue;
                }

                // Lọc chỉ các Role thực sự tồn tại trong Role enum của backend
                Set<String> allowedRoles = xRolesRaw.stream()
                        .map(r -> r.toUpperCase(Locale.ROOT))
                        .filter(validAppRoles::contains)
                        .collect(Collectors.toSet());

                HttpMethod httpMethod = HttpMethod.valueOf(method);

                // 1. Không đăng nhập -> 401
                int unauthStatus = mockMvc.perform(request(httpMethod, resolvedPath)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                        .andReturn().getResponse().getStatus();
                softly.assertThat(unauthStatus)
                        .as("Unauthenticated %s %s phải trả 401", method, rawPath)
                        .isEqualTo(401);

                // 2. Role trong x-roles -> khác 401/403; role ngoài x-roles -> 403
                for (String role : validAppRoles) {
                    AuthenticatedUser principal = new AuthenticatedUser(
                            UUID.randomUUID(),
                            "matrix-" + role.toLowerCase(Locale.ROOT),
                            Set.of(Role.valueOf(role))
                    );
                    var auth = new UsernamePasswordAuthenticationToken(
                            principal,
                            null,
                            List.of(new SimpleGrantedAuthority("ROLE_" + role))
                    );

                    int status = mockMvc.perform(request(httpMethod, resolvedPath)
                                    .with(authentication(auth))
                                    .header("If-Match", "\"0\"")
                                    .header("Idempotency-Key", UUID.randomUUID().toString())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{}"))
                            .andReturn().getResponse().getStatus();

                    if (allowedRoles.contains(role)) {
                        softly.assertThat(status)
                                .as("Allowed role %s trên %s %s không được trả 401/403", role, method, rawPath)
                                .isNotIn(401, 403);
                    } else {
                        softly.assertThat(status)
                                .as("Forbidden role %s trên %s %s phải trả 403", role, method, rawPath)
                                .isEqualTo(403);
                    }
                }
            }
        }

        softly.assertAll();
    }
}