package com.tmw.backend.matching;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.goodsreceipt.dto.CreateGoodsReceiptRequest;
import com.tmw.backend.goodsreceipt.dto.GoodsReceiptLineRequest;
import com.tmw.backend.goodsreceipt.service.GoodsReceiptService;
import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.identity.domain.Role;
import com.tmw.backend.invoice.dto.CreateInvoiceRequest;
import com.tmw.backend.invoice.dto.InvoiceLineRequest;
import com.tmw.backend.invoice.dto.InvoiceResponse;
import com.tmw.backend.invoice.service.InvoiceService;
import com.tmw.backend.masterdata.dto.TolerancePolicyRequest;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.masterdata.service.TolerancePolicyService;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;
import com.tmw.backend.testinfra.PostgresContainerBase;
import com.tmw.backend.testinfra.TestFixtures;

/**
 * - Đối chiếu đã ghi sổ là bất biến ở mức cơ sở dữ liệu, gồm cả dòng đối chiếu và bút toán.
 * - Ghi sổ là một giao dịch duy nhất: lỗi giữa chừng thì không có gì thay đổi (FR-19).
 * - policy_id và candidate_po_ids của lượt đối chiếu tự động có hiệu lực (FR-10).
 * - Mã lỗi khi tài nguyên trên đường dẫn không tồn tại là 404.
 */
@SpringBootTest
class PostedLedgerAndMatchRunOptionsIntegrationTest extends PostgresContainerBase {

    private static final BigDecimal PRICE = new BigDecimal("1000.0000");
    private static final BigDecimal VAT = new BigDecimal("0.1000");

    @Autowired private WebApplicationContext webApplicationContext;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private SupplierRepository supplierRepository;
    @Autowired private TolerancePolicyService tolerancePolicyService;
    @Autowired private PurchaseOrderService purchaseOrderService;
    @Autowired private GoodsReceiptService goodsReceiptService;
    @Autowired private InvoiceService invoiceService;

    private final Authentication matcher = auth("it-matcher", Role.MATCHER);
    private final Authentication approver = auth("it-approver", Role.APPROVER);
    private final Authentication poster = auth("it-poster", Role.POSTER);

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
    }

    // ------------------------------------------------------------------ bất biến sau ghi sổ

    @Test
    @DisplayName("Đã ghi sổ -> không thêm, sửa, xóa được dòng đối chiếu, kể cả bằng SQL trực tiếp")
    void postedMatchLines_areImmutable() throws Exception {
        UUID matchId = postedMatch();

        assertBlocked("UPDATE match_line SET matched_qty = matched_qty + 1 WHERE match_id = ?", matchId);
        assertBlocked("UPDATE match_line SET allocation_state = 'RELEASED' WHERE match_id = ?", matchId);
        assertBlocked("DELETE FROM match_line WHERE match_id = ?", matchId);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT matched_qty FROM match_line WHERE match_id = ?", BigDecimal.class, matchId))
                .isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("Chưa ghi sổ -> dòng đối chiếu vẫn thay đổi được (duyệt, hủy không bị chặn nhầm)")
    void unpostedMatchLines_canStillChange() throws Exception {
        Fixture fx = fixture("10", "10", null);
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "10", "1000"));
        UUID matchId = matchId(runAuto(invoice.id()));

        MvcResult cancelled = act(matchId, "cancel", version(matchId), matcher, "{\"reason\":\"thử\"}");

        assertThat(cancelled.getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT allocation_state FROM match_line WHERE match_id = ?", String.class, matchId))
                .isEqualTo("RELEASED");
    }

    @Test
    @DisplayName("Bút toán không sửa, không xóa được; chỉ gắn mã lệnh thanh toán đúng một lần")
    void journalEntry_isImmutableExceptOneTimePaymentInstruction() throws Exception {
        UUID matchId = postedMatch();

        assertBlocked("UPDATE journal_entry SET description = 'sửa' WHERE match_id = ?", matchId);
        assertBlocked("DELETE FROM journal_entry WHERE match_id = ?", matchId);
        jdbcTemplate.update("UPDATE journal_entry SET payment_instruction_id = gen_random_uuid() WHERE match_id = ?", matchId);
        assertBlocked("UPDATE journal_entry SET payment_instruction_id = gen_random_uuid() WHERE match_id = ?", matchId);
    }

    @Test
    @DisplayName("Không TRUNCATE được các bảng sổ")
    void ledgerTables_cannotBeTruncated() {
        for (String table : List.of("match", "match_line", "journal_entry")) {
            assertThatThrownBy(() -> jdbcTemplate.execute("TRUNCATE " + table + " CASCADE"))
                    .hasStackTraceContaining("TRUNCATE is not allowed");
        }
    }

    // ------------------------------------------------------------------ hoàn tác khi ghi sổ

    @Test
    @DisplayName("Lỗi khi tạo bút toán -> hạn mức, đối chiếu, hóa đơn, bút toán và audit giữ nguyên; hết lỗi thì ghi sổ lại được")
    void postingFailure_rollsBackEverything() throws Exception {
        Fixture fx = fixture("10", "10", null);
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "10", "1000"));
        UUID matchId = matchId(runAuto(invoice.id()));
        assertThat(act(matchId, "approve", version(matchId), approver, "{\"comment\":\"ok\"}")
                .getResponse().getStatus()).isEqualTo(200);
        long approvedVersion = version(matchId);
        Map<String, Object> before = postingState(matchId, invoice.id(), fx.poLineId(), fx.poId());

        // Bút toán là bước cuối của giao dịch: chặn đúng bước này để mọi bước trước đã chạy rồi mới lỗi
        jdbcTemplate.execute("""
                CREATE FUNCTION test_fail_journal() RETURNS TRIGGER LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.match_id = '%s' THEN RAISE EXCEPTION 'loi gia lap'; END IF;
                    RETURN NEW;
                END $$
                """.formatted(matchId));
        jdbcTemplate.execute("""
                CREATE TRIGGER trg_test_fail_journal BEFORE INSERT ON journal_entry
                FOR EACH ROW EXECUTE FUNCTION test_fail_journal()
                """);
        try {
            assertProblem(act(matchId, "post", approvedVersion, poster, "{}"), 500, "INTERNAL_SERVER_ERROR");
        } finally {
            jdbcTemplate.execute("DROP TRIGGER trg_test_fail_journal ON journal_entry");
            jdbcTemplate.execute("DROP FUNCTION test_fail_journal()");
        }

        assertThat(postingState(matchId, invoice.id(), fx.poLineId(), fx.poId())).isEqualTo(before);

        assertThat(act(matchId, "post", approvedVersion, poster, "{}").getResponse().getStatus()).isEqualTo(200);
        assertThat(postingState(matchId, invoice.id(), fx.poLineId(), fx.poId()))
                .containsEntry("match_status", "POSTED")
                .containsEntry("invoice_status", "POSTED")
                .containsEntry("line_state", "ALLOCATED")
                .containsEntry("journal_entries", 1L);
    }

    private Map<String, Object> postingState(UUID matchId, UUID invoiceId, UUID poLineId, UUID poId) {
        return jdbcTemplate.queryForMap("""
                SELECT m.status AS match_status, m.version AS match_version, m.posted_by AS match_posted_by,
                       ml.allocation_state AS line_state,
                       i.status AS invoice_status, i.version AS invoice_version, i.posted_by AS invoice_posted_by,
                       c.reserved_qty, c.allocated_qty, c.reserved_amount, c.allocated_amount, c.version AS capacity_version,
                       p.status AS po_status,
                       (SELECT COUNT(*) FROM journal_entry j WHERE j.match_id = m.id) AS journal_entries,
                       (SELECT COUNT(*) FROM audit_logs a WHERE a.entity_id IN (m.id, i.id, p.id)) AS audit_entries
                FROM match m
                JOIN match_line ml ON ml.match_id = m.id
                JOIN invoice i ON i.id = ?
                JOIN po_line_capacity c ON c.po_line_id = ?
                JOIN purchase_order p ON p.id = ?
                WHERE m.id = ?
                """, invoiceId, poLineId, poId, matchId);
    }

    // ------------------------------------------------------------------ FR-10: policy_id

    @Test
    @DisplayName("Chọn chính sách chặt hơn -> dùng đúng chính sách đó: bắt buộc GRN nên hóa đơn bị chặn")
    void policyId_stricterPolicyIsApplied() throws Exception {
        Fixture fx = fixtureWithPolicy("5.0000", false);
        UUID strict = policy(fx.supplierId(), "0.0000", true);
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "10", "1000"));

        JsonNode run = json(run(invoice.id(), "{\"policy_id\":\"" + strict + "\"}"));

        assertThat(run.get("missingGrnCount").asInt()).isEqualTo(1);
        assertThat(invoiceStatus(invoice.id())).isEqualTo("EXCEPTION");
    }

    @Test
    @DisplayName("Chọn chính sách lỏng hơn, của NCC khác, đã tắt hoặc không tồn tại -> 422, hóa đơn giữ nguyên")
    void policyId_invalidChoicesAreRejected() throws Exception {
        Fixture fx = fixture("10", "10", null);
        Fixture other = fixture("10", "10", null);
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "10", "1000"));
        UUID looser = policy(fx.supplierId(), "50.0000", true);
        UUID foreign = policy(other.supplierId(), "0.0000", true);
        UUID inactive = policy(fx.supplierId(), "0.0000", true);
        deactivate(inactive, fx.supplierId());

        assertProblem(run(invoice.id(), "{\"policy_id\":\"" + looser + "\"}"), 422, "VALIDATION_ERROR");
        assertProblem(run(invoice.id(), "{\"policy_id\":\"" + foreign + "\"}"), 422, "VALIDATION_ERROR");
        assertProblem(run(invoice.id(), "{\"policy_id\":\"" + inactive + "\"}"), 422, "RESOURCE_NOT_FOUND");
        assertProblem(run(invoice.id(), "{\"policy_id\":\"" + UUID.randomUUID() + "\"}"), 422, "RESOURCE_NOT_FOUND");
        assertThat(invoiceStatus(invoice.id())).isEqualTo("RECEIVED");
    }

    // ------------------------------------------------------------------ FR-10: candidate_po_ids

    @Test
    @DisplayName("Chỉ định PO ứng viên -> chỉ ghép vào PO đó, kể cả khi hóa đơn gợi ý PO khác")
    void candidatePoIds_restrictTheSearch() throws Exception {
        Fixture hinted = fixture("10", "10", null);
        UUID chosenLine = secondPo(hinted, "20");
        UUID chosenPo = poOf(chosenLine);
        InvoiceResponse invoice = createInvoice(hinted, line(1, null, hinted.itemCode(), "10", "1000"));

        JsonNode run = json(run(invoice.id(), "{\"candidate_po_ids\":[\"" + chosenPo + "\"]}"));

        assertThat(run.get("match").get("lines")).hasSize(1);
        assertThat(run.get("match").get("lines").get(0).get("poLineId").asText()).isEqualTo(chosenLine.toString());
    }

    @Test
    @DisplayName("Nhiều PO ứng viên -> ưu tiên theo đúng thứ tự đã gửi")
    void candidatePoIds_followRequestedOrder() throws Exception {
        Fixture first = fixture("10", "10", null);
        UUID secondLine = secondPo(first, "10");
        InvoiceResponse invoice = createInvoice(first, line(1, null, first.itemCode(), "10", "1000"));

        JsonNode run = json(run(invoice.id(),
                "{\"candidate_po_ids\":[\"" + poOf(secondLine) + "\",\"" + first.poId() + "\"]}"));

        assertThat(run.get("match").get("lines").get(0).get("poLineId").asText()).isEqualTo(secondLine.toString());
    }

    @Test
    @DisplayName("PO ứng viên không tồn tại hoặc quá 20 PO -> 422")
    void candidatePoIds_invalid() throws Exception {
        Fixture fx = fixture("10", "10", null);
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "10", "1000"));
        String tooMany = java.util.stream.Stream.generate(() -> "\"" + UUID.randomUUID() + "\"").limit(21)
                .collect(java.util.stream.Collectors.joining(","));

        assertProblem(run(invoice.id(), "{\"candidate_po_ids\":[\"" + UUID.randomUUID() + "\"]}"), 422, "RESOURCE_NOT_FOUND");
        assertProblem(run(invoice.id(), "{\"candidate_po_ids\":[" + tooMany + "]}"), 422, "VALIDATION_ERROR");
        assertThat(invoiceStatus(invoice.id())).isEqualTo("RECEIVED");
    }

    // ------------------------------------------------------------------ chính sách và mã lỗi

    @Test
    @DisplayName("Xem chính sách theo nhà cung cấp trả 200; tắt chính sách qua API có hiệu lực")
    void supplierPolicy_canBeReadAndDeactivated() throws Exception {
        Fixture fx = fixture("10", "10", null);
        UUID policyId = policy(fx.supplierId(), "0.0000", true);

        MvcResult read = mockMvc.perform(get("/api/tolerance-policies/" + policyId).with(authentication(matcher))).andReturn();
        assertThat(read.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(read).get("supplier_id").asText()).isEqualTo(fx.supplierId().toString());

        deactivate(policyId, fx.supplierId());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT is_active FROM tolerance_policy WHERE id = ?", Boolean.class, policyId)).isFalse();
    }

    @Test
    @DisplayName("Tài nguyên trên đường dẫn không tồn tại -> 404 NOT_FOUND")
    void unknownPathResource_returns404() throws Exception {
        UUID unknown = UUID.randomUUID();
        for (String path : List.of("/api/suppliers/", "/api/invoices/", "/api/matches/", "/api/purchase-orders/",
                "/api/goods-receipts/", "/api/tolerance-policies/")) {
            MvcResult result = mockMvc.perform(get(path + unknown).with(authentication(matcher))).andReturn();
            assertProblem(result, 404, "NOT_FOUND");
        }
        assertProblem(run(unknown, "{}"), 404, "NOT_FOUND");
        assertProblem(act(unknown, "cancel", 0, matcher, "{}"), 404, "NOT_FOUND");
        assertProblem(act(unknown, "approve", 0, approver, "{}"), 404, "NOT_FOUND");
        assertProblem(act(unknown, "post", 0, poster, "{}"), 404, "NOT_FOUND");
        assertProblem(perform("/api/invoices/" + unknown + "/void", 0L, approver, "{\"reason\":\"x\"}"), 404, "NOT_FOUND");
        assertProblem(perform("/api/exceptions/" + unknown + "/resolve", 0L, matcher,
                "{\"action\":\"DISMISS\",\"comment\":\"x\"}"), 404, "NOT_FOUND");
    }

    // ------------------------------------------------------------------ tiện ích

    private record Fixture(UUID supplierId, UUID poId, UUID poLineId, UUID grnLineId, String itemCode) {
    }

    /** receivedQty = null nghĩa là chưa nhập kho lần nào. */
    private Fixture fixture(String orderedQty, String receivedQty, String itemCategory) {
        String suffix = suffix();
        String itemCode = "ITEM-" + suffix;
        Supplier supplier = supplierRepository.saveAndFlush(TestFixtures.supplier().build());
        tolerancePolicyService.create(new TolerancePolicyRequest(
                "Base-" + suffix, supplier.getId(), null, null, null,
                "0.0000", "0.0000", "0.0000", true, false, true));
        PurchaseOrder po = new PurchaseOrder("PO-EXC-" + suffix, supplier.getId(), LocalDate.of(2026, 12, 1),
                com.tmw.backend.purchaseorder.CurrencyCode.VND);
        po.addLine(new PurchaseOrderLine(1, itemCode, "Hàng test", new BigDecimal(orderedQty), PRICE, VAT, itemCategory));
        po = purchaseOrderService.createOrder(po);
        UUID poLineId = po.getLines().get(0).getId();
        UUID grnLineId = receivedQty == null ? null : receive(po.getId(), poLineId, receivedQty);
        return new Fixture(supplier.getId(), po.getId(), poLineId, grnLineId, itemCode);
    }

    private UUID postedMatch() throws Exception {
        Fixture fx = fixture("10", "10", null);
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "10", "1000"));
        UUID matchId = matchId(runAuto(invoice.id()));
        assertThat(act(matchId, "approve", version(matchId), approver, "{\"comment\":\"ok\"}")
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(act(matchId, "post", version(matchId), poster, "{}").getResponse().getStatus()).isEqualTo(200);
        return matchId;
    }

    private void assertBlocked(String sql, UUID matchId) {
        assertThatThrownBy(() -> jdbcTemplate.update(sql, matchId)).hasStackTraceContaining("is immutable");
    }

    private MvcResult run(UUID invoiceId, String body) throws Exception {
        return perform("/api/invoices/" + invoiceId + "/match-runs", null, matcher, body);
    }

    private static UUID matchId(JsonNode run) {
        return UUID.fromString(run.get("match").get("id").asText());
    }

    private UUID policy(UUID supplierId, String pct, boolean requireGrn) {
        return tolerancePolicyService.create(new TolerancePolicyRequest(
                "Opt-" + suffix(), supplierId, null, null, null, pct, pct, "0.0000", requireGrn, false, true)).getId();
    }

    /** NCC mới, PO 10 đơn vị, chưa nhập kho; chính sách tự chọn có mức lệch và yêu cầu GRN theo tham số. */
    private Fixture fixtureWithPolicy(String pct, boolean requireGrn) {
        Fixture base = fixture("10", null, null);
        jdbcTemplate.update("UPDATE tolerance_policy SET is_active = FALSE WHERE supplier_id = ?", base.supplierId());
        policy(base.supplierId(), pct, requireGrn);
        return base;
    }

    private void deactivate(UUID policyId, UUID supplierId) throws Exception {
        Integer version = jdbcTemplate.queryForObject(
                "SELECT version FROM tolerance_policy WHERE id = ?", Integer.class, policyId);
        MvcResult result = mockMvc.perform(put("/api/tolerance-policies/" + policyId)
                .with(authentication(auth("it-admin", Role.ADMIN)))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .header(HttpHeaders.IF_MATCH, "\"" + version + "\"")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"name":"Đã tắt","supplier_id":"%s","qty_tolerance_pct":"0.0000",
                         "price_tolerance_pct":"0.0000","is_active":false}
                        """.formatted(supplierId))).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
    }

    /** PO thứ hai của cùng NCC, cùng mã hàng, đã nhập kho đủ. Trả về id dòng PO. */
    private UUID secondPo(Fixture fx, String qty) {
        PurchaseOrder po = new PurchaseOrder("PO-OPT-" + suffix(), fx.supplierId(), LocalDate.of(2026, 12, 1),
                com.tmw.backend.purchaseorder.CurrencyCode.VND);
        po.addLine(new PurchaseOrderLine(1, fx.itemCode(), "Hàng test", new BigDecimal(qty), PRICE, VAT, null));
        po = purchaseOrderService.createOrder(po);
        UUID lineId = po.getLines().get(0).getId();
        receive(po.getId(), lineId, qty);
        return lineId;
    }

    private UUID poOf(UUID poLineId) {
        return jdbcTemplate.queryForObject("SELECT purchase_order_id FROM po_line WHERE id = ?", UUID.class, poLineId);
    }

    private UUID receive(UUID poId, UUID poLineId, String qty) {
        return goodsReceiptService.create(new CreateGoodsReceiptRequest(
                "GRN-EXC-" + suffix(), poId, LocalDate.of(2026, 12, 2), null,
                List.of(new GoodsReceiptLineRequest(poLineId, new BigDecimal(qty), null))
        )).lines().get(0).id();
    }

    private static InvoiceLineRequest line(int no, UUID poLineId, String itemCode, String qty, String price) {
        return new InvoiceLineRequest(no, poLineId, itemCode, "Hàng test", new BigDecimal(qty), new BigDecimal(price), VAT);
    }

    private InvoiceResponse createInvoice(Fixture fx, InvoiceLineRequest... lines) {
        return invoiceService.create(new CreateInvoiceRequest(
                fx.supplierId(), fx.poId(), "1C26TST", "INV-" + suffix(), LocalDate.of(2026, 12, 10),
                CurrencyCode.VND, null, null, null, List.of(lines)));
    }

    private JsonNode runAuto(UUID invoiceId) throws Exception {
        MvcResult result = perform("/api/invoices/" + invoiceId + "/match-runs", null, matcher, "{}");
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(201);
        return json(result);
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private MvcResult act(UUID matchId, String action, long version, Authentication who, String body) throws Exception {
        return perform("/api/matches/" + matchId + "/" + action, version, who, body);
    }

    private MvcResult perform(String path, Long version, Authentication who, String body) throws Exception {
        var request = post(path)
                .with(authentication(who))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (version != null) {
            request.header(HttpHeaders.IF_MATCH, "\"" + version + "\"");
        }
        return mockMvc.perform(request).andReturn();
    }

    private void assertProblem(MvcResult result, int status, String code) throws Exception {
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(result.getResponse().getStatus()).as(body).isEqualTo(status);
        assertThat(objectMapper.readTree(body).get("code").asText()).isEqualTo(code);
    }

    private String invoiceStatus(UUID id) {
        return jdbcTemplate.queryForObject("SELECT status FROM invoice WHERE id = ?", String.class, id);
    }

    private long version(UUID matchId) {
        return jdbcTemplate.queryForObject("SELECT version FROM match WHERE id = ?", Long.class, matchId);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private static Authentication auth(String username, Role role) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), username, java.util.Set.of(role));
        return new UsernamePasswordAuthenticationToken(
                user, null, List.of(new SimpleGrantedAuthority("ROLE_" + role.name())));
    }
}
