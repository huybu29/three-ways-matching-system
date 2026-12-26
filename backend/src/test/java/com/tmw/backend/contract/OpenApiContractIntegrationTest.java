package com.tmw.backend.contract;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.yaml.snakeyaml.Yaml;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.identity.domain.AppUser;
import com.tmw.backend.identity.domain.AppUserRepository;
import com.tmw.backend.identity.domain.Role;
import com.tmw.backend.identity.domain.UserStatus;
import com.tmw.backend.testinfra.PostgresContainerBase;

/**
 * NFR-15: API chạy thật phải khớp docs/openapi.yaml.
 * - Mọi endpoint /api của ứng dụng đều có trong đặc tả và ngược lại.
 * - Mọi thao tác trong đặc tả được gọi ít nhất một lần; mã trạng thái và toàn bộ trường của phản hồi phải đúng
 *   như đặc tả (không thừa, không thiếu trường bắt buộc, đúng kiểu, đúng enum).
 */
@SpringBootTest
@SuppressWarnings("unchecked")
class OpenApiContractIntegrationTest extends PostgresContainerBase {

    private static final Set<String> HTTP_METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");

    @Autowired private WebApplicationContext webApplicationContext;
    @Autowired @Qualifier("requestMappingHandlerMapping") private RequestMappingHandlerMapping handlerMapping;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private AppUserRepository appUserRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    private MockMvc mockMvc;
    private Map<String, Object> spec;
    private final Set<String> coveredOperations = new TreeSet<>();
    private final List<String> violations = new ArrayList<>();

    private final Authentication admin = auth(UUID.randomUUID(), Role.ADMIN);
    private final Authentication matcher = auth(UUID.randomUUID(), Role.MATCHER);
    private final Authentication approver = auth(UUID.randomUUID(), Role.APPROVER);
    private final Authentication poster = auth(UUID.randomUUID(), Role.POSTER);
    private final Authentication auditor = auth(UUID.randomUUID(), Role.AUDITOR);

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        Path path = Path.of("..", "docs", "openapi.yaml");
        if (!Files.exists(path)) {
            path = Path.of("docs", "openapi.yaml");
        }
        try (InputStream in = Files.newInputStream(path)) {
            spec = new Yaml().load(in);
        }
    }

    @Test
    @DisplayName("Danh sách endpoint của ứng dụng và của đặc tả trùng khớp")
    void endpointsMatchSpecification() {
        Set<String> implemented = new TreeSet<>();
        handlerMapping.getHandlerMethods().keySet().forEach(info -> info.getPatternValues().stream()
                .filter(pattern -> pattern.startsWith("/api/"))
                .filter(pattern -> !pattern.startsWith("/api/v1/"))
                .forEach(pattern -> {
                    for (RequestMethod method : info.getMethodsCondition().getMethods()) {
                        implemented.add(method + " " + pattern.substring("/api".length()).replaceAll("\\{[^}]+}", "{}"));
                    }
                }));

        Set<String> documented = new TreeSet<>();
        specOperations().forEach(op -> documented.add(op.replaceAll("\\{[^}]+}", "{}")));

        assertThat(implemented).isEqualTo(documented);
    }

    @Test
    @DisplayName("Phản hồi của mọi thao tác khớp lược đồ trong đặc tả")
    void everyOperationReturnsDocumentedShape() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String taxCode = "07" + String.format("%08d", Math.abs(tag.hashCode() % 100_000_000));

        // --- Auth
        String username = "contract-" + tag.toLowerCase(Locale.ROOT);
        UUID userId = appUserRepository.save(AppUser.builder()
                .username(username)
                .passwordHash(passwordEncoder.encode("Contract@123"))
                .status(UserStatus.ACTIVE)
                .roles(new HashSet<>(Set.of(Role.ADMIN)))
                .build()).getId();
        call("POST", "/auth/login", Map.of(), "{\"username\":\"%s\",\"password\":\"Contract@123\"}".formatted(username), null, null, 200);
        call("POST", "/auth/login", Map.of(), "{\"username\":\"%s\",\"password\":\"sai\"}".formatted(username), null, null, 401);
        call("GET", "/auth/me", Map.of(), null, auth(userId, Role.ADMIN), null, 200);

        // --- Danh mục
        String supplierBody = "{\"code\":\"CT-%s\",\"name\":\"NCC %s\",\"tax_code\":\"%s\"}".formatted(tag, tag, taxCode);
        JsonNode supplier = call("POST", "/suppliers", Map.of(), supplierBody, admin, null, 201);
        String supplierId = supplier.get("id").asText();
        call("POST", "/suppliers", Map.of(), supplierBody, admin, null, 409);
        call("POST", "/suppliers", Map.of(), "{}", admin, null, 422);
        call("GET", "/suppliers", Map.of(), null, admin, null, 200);
        call("GET", "/suppliers/{supplierId}", Map.of("supplierId", supplierId), null, admin, null, 200);
        call("GET", "/suppliers/{supplierId}", Map.of("supplierId", UUID.randomUUID().toString()), null, admin, null, 404);
        call("PUT", "/suppliers/{supplierId}", Map.of("supplierId", supplierId), supplierBody, admin, null, 428);
        call("PUT", "/suppliers/{supplierId}", Map.of("supplierId", supplierId), supplierBody, admin, 99L, 412);
        call("PUT", "/suppliers/{supplierId}", Map.of("supplierId", supplierId), supplierBody, admin, 0L, 200);

        String policyBody = """
                {"name":"CT %s","supplier_id":"%s","qty_tolerance_pct":"0.0000","price_tolerance_pct":"0.0000",
                 "amount_tolerance_abs":"0.0000","require_grn":true,"is_default":false,"is_active":true}
                """.formatted(tag, supplierId);
        JsonNode policy = call("POST", "/tolerance-policies", Map.of(), policyBody, admin, null, 201);
        Map<String, String> policyVars = Map.of("policyId", policy.get("id").asText());
        call("GET", "/tolerance-policies", Map.of(), null, admin, null, 200);
        call("GET", "/tolerance-policies/{policyId}", policyVars, null, admin, null, 200);
        call("PUT", "/tolerance-policies/{policyId}", policyVars, policyBody, admin, policy.get("version").asLong(), 200);

        // --- Chứng từ
        JsonNode po = createPo(supplierId, "PO-CT-" + tag, "ITEM-" + tag, 100);
        String poId = po.get("id").asText();
        String poLineId = po.get("lines").get(0).get("id").asText();
        call("GET", "/purchase-orders", Map.of(), null, matcher, null, 200);
        call("GET", "/purchase-orders/{poId}", Map.of("poId", poId), null, matcher, null, 200);
        call("GET", "/purchase-orders/{poId}/lines/{lineId}/capacity",
                Map.of("poId", poId, "lineId", poLineId), null, matcher, null, 200);

        JsonNode grn = call("POST", "/goods-receipts", Map.of(), """
                {"grn_number":"GRN-CT-%s","purchase_order_id":"%s","received_date":"2026-12-02",
                 "lines":[{"po_line_id":"%s","received_qty":100}]}
                """.formatted(tag, poId, poLineId), matcher, null, 201);
        String grnLineId = grn.get("lines").get(0).get("id").asText();
        call("GET", "/goods-receipts", Map.of(), null, matcher, null, 200);
        call("GET", "/goods-receipts/{grnId}", Map.of("grnId", grn.get("id").asText()), null, matcher, null, 200);

        JsonNode posted = createInvoice(supplierId, poId, poLineId, "A" + tag, "ITEM-" + tag, 10, 1000, 201);
        createInvoice(supplierId, poId, poLineId, "A" + tag, "ITEM-" + tag, 10, 1000, 409);
        call("GET", "/invoices", Map.of(), null, matcher, null, 200);
        call("GET", "/invoices/{invoiceId}", Map.of("invoiceId", posted.get("id").asText()), null, matcher, null, 200);

        // Ngoại lệ trùng ở trên phải xử lý xong mới đối chiếu tiếp được
        resolveOpenExceptions(posted.get("id").asText());

        // --- Đối chiếu, duyệt, ghi sổ
        JsonNode run = call("POST", "/invoices/{invoiceId}/match-runs", Map.of("invoiceId", posted.get("id").asText()),
                "{\"candidate_po_ids\":[\"%s\"]}".formatted(poId), matcher, null, 201);
        String matchId = run.get("match").get("id").asText();
        call("GET", "/matches", Map.of(), null, matcher, null, 200);
        JsonNode detail = call("GET", "/matches/{matchId}", Map.of("matchId", matchId), null, matcher, null, 200);
        JsonNode approved = call("POST", "/matches/{matchId}/approve", Map.of("matchId", matchId),
                "{\"comment\":\"ok\"}", approver, detail.get("version").asLong(), 200);
        call("POST", "/matches/{matchId}/post", Map.of("matchId", matchId), "{}",
                poster, approved.get("version").asLong(), 200);

        // --- Ghép tay, vượt hạn mức, hủy, từ chối, hủy hóa đơn
        JsonNode manualInvoice = createInvoice(supplierId, poId, poLineId, "B" + tag, "ITEM-" + tag, 5, 1000, 201);
        JsonNode manual = manualMatch(manualInvoice, poLineId, grnLineId, 5, 201);
        call("POST", "/matches/{matchId}/cancel", Map.of("matchId", manual.get("id").asText()),
                "{\"reason\":\"thử\"}", matcher, manual.get("version").asLong(), 200);
        JsonNode tooBig = createInvoice(supplierId, poId, poLineId, "C" + tag, "ITEM-" + tag, 500, 1000, 201);
        JsonNode capacityProblem = manualMatch(tooBig, poLineId, grnLineId, 500, 409);
        assertThat(capacityProblem.get("capacity").get("remainingQty").decimalValue())
                .isEqualByComparingTo(new BigDecimal("90"));
        call("POST", "/invoices/{invoiceId}/void", Map.of("invoiceId", tooBig.get("id").asText()),
                "{\"reason\":\"thử\"}", approver, version("invoice", tooBig), 200);
        JsonNode rejected = manualMatch(manualInvoice, poLineId, grnLineId, 5, 201);
        call("POST", "/matches/{matchId}/reject", Map.of("matchId", rejected.get("id").asText()),
                "{\"reason\":\"thử\"}", approver, rejected.get("version").asLong(), 200);

        // --- Ngoại lệ
        JsonNode variance = createInvoice(supplierId, poId, poLineId, "D" + tag, "ITEM-" + tag, 5, 1300, 201);
        call("POST", "/invoices/{invoiceId}/match-runs", Map.of("invoiceId", variance.get("id").asText()),
                "{}", matcher, null, 201);
        call("GET", "/exceptions", Map.of(), null, matcher, null, 200);
        resolveOpenExceptions(variance.get("id").asText());

        // --- Kiểm toán, báo cáo, đóng PO
        call("GET", "/audit-logs", Map.of(), null, auditor, null, 200);
        call("GET", "/reports/vat-input", Map.of("?period", "2026-12"), null, auditor, null, 200);
        JsonNode toClose = createPo(supplierId, "PO-CL-" + tag, "ITEM-CL-" + tag, 1);
        Map<String, String> closeVars = Map.of("poId", toClose.get("id").asText());
        call("POST", "/purchase-orders/{poId}/close", closeVars, null, approver, null, 428);
        call("POST", "/purchase-orders/{poId}/close", closeVars, null, approver, 99L, 412);
        call("POST", "/purchase-orders/{poId}/close", closeVars, null, approver, toClose.get("version").asLong(), 200);

        assertThat(violations).as("Sai lệch giữa API và docs/openapi.yaml").isEmpty();
        assertThat(coveredOperations).as("Mọi thao tác trong đặc tả phải được gọi thành công").isEqualTo(specOperations());
    }

    // ------------------------------------------------------------------ gọi API

    private JsonNode createPo(String supplierId, String number, String itemCode, int qty) throws Exception {
        return call("POST", "/purchase-orders", Map.of(), """
                {"po_number":"%s","supplier_id":"%s","order_date":"2026-12-01","currency":"VND",
                 "lines":[{"line_no":1,"item_code":"%s","ordered_qty":%d,"unit_price":"1000.0000","vat_rate":0.1}]}
                """.formatted(number, supplierId, itemCode, qty), matcher, null, 201);
    }

    private JsonNode createInvoice(
            String supplierId, String poId, String poLineId, String number, String itemCode,
            int qty, int price, int expectedStatus
    ) throws Exception {
        return call("POST", "/invoices", Map.of(), """
                {"supplier_id":"%s","purchase_order_id":"%s","invoice_series":"1C26TCT","invoice_number":"%s",
                 "issue_date":"2026-12-10","currency":"VND",
                 "lines":[{"line_no":1,"po_line_id":"%s","item_code":"%s","qty":%d,"unit_price":%d,"vat_rate":0.1}]}
                """.formatted(supplierId, poId, number, poLineId, itemCode, qty, price), matcher, null, expectedStatus);
    }

    private JsonNode manualMatch(JsonNode invoice, String poLineId, String grnLineId, int qty, int expectedStatus)
            throws Exception {
        return call("POST", "/matches", Map.of(), """
                {"invoice_id":"%s","allocations":[
                  {"invoice_line_id":"%s","po_line_id":"%s","grn_line_id":"%s","qty":"%d"}]}
                """.formatted(invoice.get("id").asText(), invoice.get("lines").get(0).get("id").asText(),
                poLineId, grnLineId, qty), matcher, null, expectedStatus);
    }

    private void resolveOpenExceptions(String invoiceId) throws Exception {
        for (Map<String, Object> row : jdbcTemplate.queryForList(
                "SELECT id, version FROM match_exception WHERE invoice_id = ?::uuid AND status = 'OPEN'", invoiceId)) {
            call("POST", "/exceptions/{exceptionId}/resolve", Map.of("exceptionId", row.get("id").toString()),
                    "{\"action\":\"DISMISS\",\"comment\":\"thử\"}", matcher, ((Number) row.get("version")).longValue(), 200);
        }
    }

    private long version(String table, JsonNode entity) {
        return jdbcTemplate.queryForObject(
                "SELECT version FROM " + table + " WHERE id = ?::uuid", Long.class, entity.get("id").asText());
    }

    private JsonNode call(
            String method, String template, Map<String, String> vars, String body,
            Authentication who, Long ifMatch, int expectedStatus
    ) throws Exception {
        String path = "/api" + template;
        var pathVars = new LinkedHashMap<>(vars);
        String period = pathVars.remove("?period");
        for (var entry : pathVars.entrySet()) {
            path = path.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        var builder = request(HttpMethod.valueOf(method), path).contentType(MediaType.APPLICATION_JSON);
        if (period != null) {
            builder.param("period", period);
        }
        if (who != null) {
            builder.with(authentication(who));
        }
        if (body != null) {
            builder.content(body);
        }
        if (!"GET".equals(method)) {
            builder.header("Idempotency-Key", UUID.randomUUID().toString());
        }
        if (ifMatch != null) {
            builder.header(HttpHeaders.IF_MATCH, "\"" + ifMatch + "\"");
        }
        MvcResult result = mockMvc.perform(builder).andReturn();
        String content = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        String label = method + " " + template;
        assertThat(result.getResponse().getStatus()).as("%s: %s", label, content).isEqualTo(expectedStatus);

        Map<String, Object> operation = map(map(map(spec.get("paths")).get(template)).get(method.toLowerCase(Locale.ROOT)));
        Object documented = map(operation.get("responses")).get(String.valueOf(expectedStatus));
        JsonNode json = objectMapper.readTree(content);
        if (documented == null) {
            violations.add(label + ": mã " + expectedStatus + " không có trong đặc tả");
            return json;
        }
        Map<String, Object> media = map(resolve(map(documented)).get("content"));
        String expectedType = expectedStatus < 400 ? "application/json" : "application/problem+json";
        assertThat(result.getResponse().getContentType()).as(label).startsWith(expectedType);
        validate(label + " " + expectedStatus, json, map(map(media.get(expectedType)).get("schema")));
        if (expectedStatus < 400) {
            coveredOperations.add(label);
        }
        return json;
    }

    // ------------------------------------------------------------------ so khớp lược đồ

    private void validate(String at, JsonNode node, Map<String, Object> rawSchema) {
        Map<String, Object> schema = flatten(rawSchema);
        if (node.isNull()) {
            if (!Boolean.TRUE.equals(schema.get("nullable"))) {
                violations.add(at + ": null nhưng đặc tả không cho phép null");
            }
            return;
        }
        String type = (String) schema.getOrDefault("type", "object");
        boolean typeOk = switch (type) {
            case "string" -> node.isTextual();
            case "integer" -> node.isIntegralNumber();
            case "number" -> node.isNumber();
            case "boolean" -> node.isBoolean();
            case "array" -> node.isArray();
            default -> node.isObject();
        };
        if (!typeOk) {
            violations.add(at + ": đặc tả là " + type + " nhưng nhận " + node.getNodeType());
            return;
        }
        if (schema.get("enum") instanceof List<?> allowed && !allowed.contains(node.asText())) {
            violations.add(at + ": giá trị '" + node.asText() + "' ngoài enum");
        }
        if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                validate(at + "[]", node.get(i), map(schema.get("items")));
            }
        }
        if (node.isObject()) {
            Map<String, Object> properties = map(schema.get("properties"));
            for (Object required : (List<Object>) schema.getOrDefault("required", List.of())) {
                if (!node.has((String) required)) {
                    violations.add(at + ": thiếu trường bắt buộc '" + required + "'");
                }
            }
            node.properties().forEach(field -> {
                if (properties.containsKey(field.getKey())) {
                    validate(at + "." + field.getKey(), field.getValue(), map(properties.get(field.getKey())));
                } else if (!Boolean.TRUE.equals(schema.get("additionalProperties"))) {
                    violations.add(at + ": trường '" + field.getKey() + "' không có trong đặc tả");
                }
            });
        }
    }

    /** Giải $ref và gộp allOf thành một lược đồ phẳng. */
    private Map<String, Object> flatten(Map<String, Object> rawSchema) {
        Map<String, Object> schema = new LinkedHashMap<>(resolve(rawSchema));
        List<Object> parts = (List<Object>) schema.remove("allOf");
        if (parts == null) {
            return schema;
        }
        Map<String, Object> merged = new LinkedHashMap<>();
        Map<String, Object> properties = new LinkedHashMap<>();
        List<Object> required = new ArrayList<>();
        for (Object part : parts) {
            Map<String, Object> flat = flatten(map(part));
            merged.putAll(flat);
            properties.putAll(map(flat.get("properties")));
            required.addAll((List<Object>) flat.getOrDefault("required", List.of()));
        }
        merged.putAll(schema);
        merged.put("properties", properties);
        merged.put("required", required);
        return merged;
    }

    private Map<String, Object> resolve(Map<String, Object> node) {
        Object ref = node.get("$ref");
        if (ref == null) {
            return node;
        }
        Object current = spec;
        for (String part : ((String) ref).substring(2).split("/")) {
            current = map(current).get(part);
        }
        assertThat(current).as("$ref không tồn tại: %s", ref).isNotNull();
        return resolve(map(current));
    }

    private Set<String> specOperations() {
        Set<String> operations = new TreeSet<>();
        map(spec.get("paths")).forEach((path, item) -> map(item).keySet().stream()
                .map(method -> method.toUpperCase(Locale.ROOT))
                .filter(HTTP_METHODS::contains)
                .forEach(method -> operations.add(method + " " + path)));
        return operations;
    }

    private static Map<String, Object> map(Object value) {
        return value == null ? Map.of() : (Map<String, Object>) value;
    }

    private static Authentication auth(UUID id, Role role) {
        return new UsernamePasswordAuthenticationToken(
                new AuthenticatedUser(id, "contract-" + role, Set.of(role)), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role.name())));
    }
}
