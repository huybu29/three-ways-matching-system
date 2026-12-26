package com.tmw.backend.posting;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.allocation.api.CapacitySnapshot;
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
import com.tmw.backend.testinfra.ConcurrentTestRunner;
import com.tmw.backend.testinfra.PostgresContainerBase;
import com.tmw.backend.testinfra.TestFixtures;

/**
 * Các kịch bản toàn vẹn đi qua API thật, từ HTTP xuống PostgreSQL:
 * không hạch toán hóa đơn ghép thiếu, hủy hóa đơn phải hoàn hạn mức, dữ liệu trùng gửi đồng thời phải trả 409.
 */
@SpringBootTest
class InvoiceSettlementIntegrityIntegrationTest extends PostgresContainerBase {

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
    @Autowired private CapacityAllocationService capacityAllocationService;

    private final Authentication matcher = auth("it-matcher", Role.MATCHER);
    private final Authentication approver = auth("it-approver", Role.APPROVER);
    private final Authentication poster = auth("it-poster", Role.POSTER);

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
    }

    // ------------------------------------------------------------------ ghép thiếu

    @Test
    @DisplayName("Ghép tay 10/100 rồi duyệt -> 409, hóa đơn không được duyệt")
    void approve_partiallyMatchedInvoice_returns409() throws Exception {
        Fixture fx = fixture("10");
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "100"));
        MatchRef match = manualMatch(invoice.id(), fx, "10");

        MvcResult result = act(match.id(), "approve", match.version(), approver, "{\"comment\":\"ok\"}");

        assertProblem(result, 409, "INVALID_STATE_TRANSITION");
        assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("dòng 1 còn 90");
        assertThat(invoiceStatus(invoice.id())).isEqualTo("MATCHED");
        assertThat(matchStatus(match.id())).isEqualTo("PROPOSED");
    }

    @Test
    @DisplayName("Bỏ qua MISSING_PO của một dòng không làm hóa đơn ghép thiếu trở nên duyệt được")
    void approve_afterDismissingMissingPoOfUnmatchedLine_returns409() throws Exception {
        Fixture fx = fixture("10");
        InvoiceResponse invoice = createInvoice(fx,
                line(1, fx.poLineId(), fx.itemCode(), "10"),
                line(2, null, "KHONG-CO-PO", "5"));
        MatchRef match = autoMatch(invoice.id());

        UUID exceptionId = jdbcTemplate.queryForObject(
                "SELECT id FROM match_exception WHERE invoice_id = ? AND status = 'OPEN'", UUID.class, invoice.id());
        Long exceptionVersion = jdbcTemplate.queryForObject(
                "SELECT version FROM match_exception WHERE id = ?", Long.class, exceptionId);
        MvcResult dismissed = perform("/api/exceptions/" + exceptionId + "/resolve", exceptionVersion, matcher,
                "{\"action\":\"DISMISS\",\"comment\":\"bỏ qua\"}");
        assertThat(dismissed.getResponse().getStatus()).isEqualTo(200);

        MvcResult result = act(match.id(), "approve", match.version(), approver, "{\"comment\":\"ok\"}");

        assertProblem(result, 409, "INVALID_STATE_TRANSITION");
        assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("dòng 2 còn 5");
    }

    @Test
    @DisplayName("Đối chiếu ghép thiếu đã APPROVED từ trước cũng không hạch toán được, hạn mức và bút toán giữ nguyên")
    void post_partiallyMatchedInvoiceApprovedEarlier_returns409AndChangesNothing() throws Exception {
        Fixture fx = fixture("10");
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "100"));
        MatchRef match = manualMatch(invoice.id(), fx, "10");
        // Mô phỏng dữ liệu đã được duyệt trước khi có kiểm tra ghép đủ
        jdbcTemplate.update("UPDATE match SET status = 'APPROVED', approved_by = ? WHERE id = ?",
                userId(approver), match.id());
        jdbcTemplate.update("UPDATE invoice SET status = 'APPROVED', approved_by = ? WHERE id = ?",
                userId(approver), invoice.id());

        MvcResult result = act(match.id(), "post", match.version(), poster, "{}");

        assertProblem(result, 409, "INVALID_STATE_TRANSITION");
        assertThat(invoiceStatus(invoice.id())).isEqualTo("APPROVED");
        assertThat(journalCount(match.id())).isZero();
        assertCapacity(fx.poLineId(), "10", "0");
    }

    @Test
    @DisplayName("Ghép đủ mọi dòng -> duyệt và hạch toán bình thường")
    void fullyMatchedInvoice_canStillBeApprovedAndPosted() throws Exception {
        Fixture fx = fixture("10");
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "10"));
        MatchRef match = manualMatch(invoice.id(), fx, "10");

        MvcResult approved = act(match.id(), "approve", match.version(), approver, "{\"comment\":\"ok\"}");
        assertThat(approved.getResponse().getStatus()).isEqualTo(200);
        MvcResult posted = act(match.id(), "post", version(match.id()), poster, "{}");

        assertThat(posted.getResponse().getStatus()).isEqualTo(200);
        assertThat(invoiceStatus(invoice.id())).isEqualTo("POSTED");
        assertThat(journalCount(match.id())).isEqualTo(1);
        assertCapacity(fx.poLineId(), "0", "10");
    }

    // ------------------------------------------------------------------ hủy hóa đơn

    @ParameterizedTest(name = "đối chiếu đã duyệt = {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("Hủy hóa đơn đang có đối chiếu -> hủy đối chiếu, hoàn hạn mức, hóa đơn nhập lại ghép được")
    void voidInvoice_withActiveMatch_cancelsMatchAndReleasesCapacity(boolean approvedFirst) throws Exception {
        Fixture fx = fixture("10");
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "10"));
        MatchRef match = autoMatch(invoice.id());
        if (approvedFirst) {
            MvcResult approved = act(match.id(), "approve", match.version(), approver, "{\"comment\":\"ok\"}");
            assertThat(approved.getResponse().getStatus()).isEqualTo(200);
        }
        assertCapacity(fx.poLineId(), "10", "0");

        MvcResult result = voidInvoice(invoice.id());

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).get("status").asText())
                .isEqualTo("VOID");
        assertThat(invoiceStatus(invoice.id())).isEqualTo("VOID");
        assertThat(matchStatus(match.id())).isEqualTo("CANCELLED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT allocation_state FROM match WHERE id = ?", String.class, match.id())).isEqualTo("RELEASED");
        assertThat(jdbcTemplate.queryForList(
                "SELECT allocation_state FROM match_line WHERE match_id = ?", String.class, match.id()))
                .containsOnly("RELEASED");
        assertCapacity(fx.poLineId(), "0", "0");

        // Audit: hóa đơn VOID có đúng giá trị trước, đối chiếu có bản ghi hủy riêng
        String expectedBefore = approvedFirst ? "APPROVED" : "MATCHED";
        assertThat(jdbcTemplate.queryForList("""
                SELECT before_data ->> 'status' FROM audit_logs
                WHERE entity_type = 'INVOICE' AND action = 'VOID' AND entity_id = ?
                """, String.class, invoice.id())).containsExactly(expectedBefore);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM audit_logs
                WHERE entity_type = 'MATCH' AND action = 'CANCEL_MATCH' AND entity_id = ?
                """, Long.class, match.id())).isEqualTo(1L);

        // Hóa đơn nhập lại dùng được phần hạn mức vừa hoàn
        InvoiceResponse again = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "10"));
        autoMatch(again.id());
        assertThat(invoiceStatus(again.id())).isEqualTo("MATCHED");
        assertCapacity(fx.poLineId(), "10", "0");
    }

    @Test
    @DisplayName("Hủy hóa đơn sai phiên bản -> 412, đối chiếu và hạn mức giữ nguyên")
    void voidInvoice_withStaleVersion_keepsMatchAndCapacity() throws Exception {
        Fixture fx = fixture("10");
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "10"));
        MatchRef match = autoMatch(invoice.id());

        MvcResult result = perform("/api/invoices/" + invoice.id() + "/void", 0L, approver, "{\"reason\":\"sai\"}");

        assertProblem(result, 412, "VERSION_CONFLICT");
        assertThat(matchStatus(match.id())).isEqualTo("PROPOSED");
        assertCapacity(fx.poLineId(), "10", "0");
    }

    // ------------------------------------------------------------------ trùng đồng thời

    @Test
    @DisplayName("12 request đồng thời cùng một hóa đơn -> đúng 1 thành công, còn lại 409 DUPLICATE_INVOICE")
    void concurrentDuplicateInvoices_returnSingle201AndRest409() throws Exception {
        Fixture fx = fixture("10");
        String body = """
                {"supplier_id":"%s","purchase_order_id":"%s","invoice_series":"1C26RACE","invoice_number":"%s",
                 "issue_date":"2026-12-10","currency":"VND",
                 "lines":[{"line_no":1,"po_line_id":"%s","item_code":"%s","qty":1,"unit_price":1000,"vat_rate":0.1}]}
                """.formatted(fx.supplierId(), fx.poId(), suffix(), fx.poLineId(), fx.itemCode());

        assertSingleWinner("/api/invoices", body, "DUPLICATE_INVOICE");
    }

    @Test
    @DisplayName("12 request đồng thời cùng số PO -> đúng 1 thành công, còn lại 409 DUPLICATE_RESOURCE")
    void concurrentDuplicatePurchaseOrders_returnSingle201AndRest409() throws Exception {
        Fixture fx = fixture("10");
        String body = """
                {"po_number":"PO-RACE-%s","supplier_id":"%s","order_date":"2026-12-01","currency":"VND",
                 "lines":[{"line_no":1,"item_code":"A","ordered_qty":1,"unit_price":1,"vat_rate":0}]}
                """.formatted(suffix(), fx.supplierId());

        assertSingleWinner("/api/purchase-orders", body, "DUPLICATE_RESOURCE");
    }

    private void assertSingleWinner(String path, String body, String expectedCode) throws Exception {
        List<Callable<MvcResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            tasks.add(() -> perform(path, null, matcher, body));
        }
        List<MvcResult> results = ConcurrentTestRunner.runTasks(tasks).successValues();

        assertThat(results).hasSize(12);
        assertThat(results).filteredOn(r -> r.getResponse().getStatus() == 201).hasSize(1);
        for (MvcResult r : results) {
            if (r.getResponse().getStatus() != 201) {
                assertProblem(r, 409, expectedCode);
            }
        }
    }

    // ------------------------------------------------------------------ tiện ích

    private record Fixture(UUID supplierId, UUID poId, UUID poLineId, UUID grnLineId, String itemCode) {
    }

    private record MatchRef(UUID id, long version) {
    }

    private Fixture fixture(String qty) {
        String suffix = suffix();
        String itemCode = "ITEM-" + suffix;
        Supplier supplier = supplierRepository.saveAndFlush(TestFixtures.supplier().build());
        tolerancePolicyService.create(new TolerancePolicyRequest(
                "Settle-" + suffix, supplier.getId(), null, null, null,
                "0.0000", "0.0000", "0.0000", true, false, true));
        PurchaseOrder po = new PurchaseOrder("PO-STL-" + suffix, supplier.getId(), LocalDate.of(2026, 12, 1),
                com.tmw.backend.purchaseorder.CurrencyCode.VND);
        po.addLine(new PurchaseOrderLine(1, itemCode, "Hàng test", new BigDecimal(qty), PRICE, VAT));
        po = purchaseOrderService.createOrder(po);
        UUID poLineId = po.getLines().get(0).getId();
        UUID grnLineId = goodsReceiptService.create(new CreateGoodsReceiptRequest(
                "GRN-STL-" + suffix, po.getId(), LocalDate.of(2026, 12, 2), null,
                List.of(new GoodsReceiptLineRequest(poLineId, new BigDecimal(qty), null))
        )).lines().get(0).id();
        return new Fixture(supplier.getId(), po.getId(), poLineId, grnLineId, itemCode);
    }

    private static InvoiceLineRequest line(int no, UUID poLineId, String itemCode, String qty) {
        return new InvoiceLineRequest(no, poLineId, itemCode, "Hàng test", new BigDecimal(qty), PRICE, VAT);
    }

    private InvoiceResponse createInvoice(Fixture fx, InvoiceLineRequest... lines) {
        return invoiceService.create(new CreateInvoiceRequest(
                fx.supplierId(), fx.poId(), "1C26TST", "INV-" + suffix(), LocalDate.of(2026, 12, 10),
                CurrencyCode.VND, null, null, null, List.of(lines)));
    }

    private MatchRef autoMatch(UUID invoiceId) throws Exception {
        MvcResult result = perform("/api/invoices/" + invoiceId + "/match-runs", null, matcher, "{}");
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return matchRef(objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).get("match"));
    }

    private MatchRef manualMatch(UUID invoiceId, Fixture fx, String qty) throws Exception {
        UUID invoiceLineId = jdbcTemplate.queryForObject(
                "SELECT id FROM invoice_line WHERE invoice_id = ? AND line_no = 1", UUID.class, invoiceId);
        MvcResult result = perform("/api/matches", null, matcher, """
                {"invoice_id":"%s","allocations":[
                  {"invoice_line_id":"%s","po_line_id":"%s","grn_line_id":"%s","qty":"%s"}]}
                """.formatted(invoiceId, invoiceLineId, fx.poLineId(), fx.grnLineId(), qty));
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return matchRef(objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)));
    }

    private static MatchRef matchRef(JsonNode node) {
        return new MatchRef(UUID.fromString(node.get("id").asText()), node.get("version").asLong());
    }

    private MvcResult act(UUID matchId, String action, long version, Authentication who, String body) throws Exception {
        return perform("/api/matches/" + matchId + "/" + action, version, who, body);
    }

    private MvcResult voidInvoice(UUID invoiceId) throws Exception {
        Long version = jdbcTemplate.queryForObject("SELECT version FROM invoice WHERE id = ?", Long.class, invoiceId);
        return perform("/api/invoices/" + invoiceId + "/void", version, approver, "{\"reason\":\"nhập sai\"}");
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

    private void assertCapacity(UUID poLineId, String reserved, String allocated) {
        CapacitySnapshot snapshot = capacityAllocationService.getSnapshot(poLineId);
        assertThat(snapshot.reservedQty()).isEqualByComparingTo(reserved);
        assertThat(snapshot.allocatedQty()).isEqualByComparingTo(allocated);
        assertThat(snapshot.reservedAmount()).isEqualByComparingTo(new BigDecimal(reserved).multiply(PRICE));
    }

    private String invoiceStatus(UUID id) {
        return jdbcTemplate.queryForObject("SELECT status FROM invoice WHERE id = ?", String.class, id);
    }

    private String matchStatus(UUID id) {
        return jdbcTemplate.queryForObject("SELECT status FROM match WHERE id = ?", String.class, id);
    }

    private long version(UUID matchId) {
        return jdbcTemplate.queryForObject("SELECT version FROM match WHERE id = ?", Long.class, matchId);
    }

    private long journalCount(UUID matchId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM journal_entry WHERE match_id = ?", Long.class, matchId);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private static UUID userId(Authentication auth) {
        return ((AuthenticatedUser) auth.getPrincipal()).id();
    }

    private static Authentication auth(String username, Role role) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), username, java.util.Set.of(role));
        return new UsernamePasswordAuthenticationToken(
                user, null, List.of(new SimpleGrantedAuthority("ROLE_" + role.name())));
    }
}
