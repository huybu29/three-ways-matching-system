package com.tmw.backend.matchexception;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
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
import com.tmw.backend.testinfra.PostgresContainerBase;
import com.tmw.backend.testinfra.TestFixtures;

/**
 * Mỗi loại ngoại lệ phải được sinh từ thao tác nghiệp vụ thật và xử lý được đến cùng;
 * mọi thay đổi trạng thái hóa đơn phải có audit trước/sau; chính sách theo nhóm hàng phải có hiệu lực.
 */
@SpringBootTest
class ExceptionAuditAndPolicyIntegrationTest extends PostgresContainerBase {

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

    // ------------------------------------------------------------------ FR-21: sinh đúng loại

    @Test
    @DisplayName("Hóa đơn 12, đã nhập kho 10 -> QTY_VARIANCE (+20%), không phải MISSING_GRN")
    void autoMatch_invoiceQtyAboveReceived_createsQtyVariance() throws Exception {
        Fixture fx = fixture("100", "10", null);
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "12", "1000"));

        JsonNode run = runAuto(invoice.id());

        assertThat(run.get("invoiceStatus").asText()).isEqualTo("EXCEPTION");
        assertThat(run.get("varianceExceptionCount").asInt()).isEqualTo(1);
        assertThat(openTypes(invoice.id())).containsExactly("QTY_VARIANCE");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT (details ->> 'variance_pct')::numeric FROM match_exception WHERE invoice_id = ?",
                BigDecimal.class, invoice.id())).isEqualByComparingTo("20");
        assertCapacity(fx.poLineId(), "0", "0");
    }

    @Test
    @DisplayName("Chưa nhập kho lần nào -> vẫn là MISSING_GRN")
    void autoMatch_withoutAnyGrn_createsMissingGrn() throws Exception {
        Fixture fx = fixture("100", null, null);
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "12", "1000"));

        runAuto(invoice.id());

        assertThat(openTypes(invoice.id())).containsExactly("MISSING_GRN");
    }

    @Test
    @DisplayName("PO đã dùng hết hạn mức -> CAPACITY_EXCEEDED, không báo nhầm MISSING_PO")
    void autoMatch_exhaustedPo_createsCapacityExceeded() throws Exception {
        Fixture fx = fixture("10", "10", null);
        runAuto(createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "10", "1000")).id());
        InvoiceResponse second = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "5", "1000"));

        runAuto(second.id());

        assertThat(openTypes(second.id())).containsExactly("CAPACITY_EXCEEDED");
    }

    @Test
    @DisplayName("Mã hàng không có trên PO nào -> MISSING_PO")
    void autoMatch_unknownItem_createsMissingPo() throws Exception {
        Fixture fx = fixture("10", "10", null);
        InvoiceResponse invoice = createInvoice(fx, line(1, null, "LA-" + suffix(), "5", "1000"));

        runAuto(invoice.id());

        assertThat(openTypes(invoice.id())).containsExactly("MISSING_PO");
    }

    @Test
    @DisplayName("Nhập trùng hóa đơn -> 409, hóa đơn gốc có đúng 1 DUPLICATE_INVOICE và đối chiếu được sau khi bỏ qua")
    void duplicateInvoice_recordsExceptionOnOriginalAndCanBeResolved() throws Exception {
        Fixture fx = fixture("10", "10", null);
        String number = "DUP-" + suffix();
        String body = """
                {"supplier_id":"%s","purchase_order_id":"%s","invoice_series":"1C26DUP","invoice_number":"%s",
                 "issue_date":"2026-12-10","currency":"VND",
                 "lines":[{"line_no":1,"po_line_id":"%s","item_code":"%s","qty":10,"unit_price":1000,"vat_rate":0.1}]}
                """.formatted(fx.supplierId(), fx.poId(), number, fx.poLineId(), fx.itemCode());
        MvcResult first = perform("/api/invoices", null, matcher, body);
        UUID originalId = UUID.fromString(json(first).get("id").asText());

        assertProblem(perform("/api/invoices", null, matcher, body), 409, "DUPLICATE_INVOICE");
        assertProblem(perform("/api/invoices", null, matcher, body), 409, "DUPLICATE_INVOICE");
        assertThat(openTypes(originalId)).containsExactly("DUPLICATE_INVOICE");

        runAuto(originalId);
        assertThat(invoiceStatus(originalId)).isEqualTo("EXCEPTION");

        resolve(originalId, "DUPLICATE_INVOICE", "DISMISS");
        runAuto(originalId);
        assertThat(invoiceStatus(originalId)).isEqualTo("MATCHED");
    }

    // ------------------------------------------------------------------ ghép tay

    @Test
    @DisplayName("Ghép tay lệch giá -> hóa đơn EXCEPTION")
    void manualMatch_withPriceVariance_marksInvoiceException() throws Exception {
        Fixture fx = fixture("10", "10", null);
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "10", "1300"));

        manualMatch(invoice.id(), fx.poLineId(), fx.grnLineId(), "10");

        assertThat(invoiceStatus(invoice.id())).isEqualTo("EXCEPTION");
        assertThat(openTypes(invoice.id())).containsExactlyInAnyOrder("PRICE_VARIANCE", "AMOUNT_VARIANCE");
    }

    @Test
    @DisplayName("Giao từng phần: ghép 4/10 của dòng PO và 4/10 của dòng GRN không bị báo lệch số lượng")
    void manualMatch_partialDelivery_hasNoFalseQtyVariance() throws Exception {
        Fixture fx = fixture("10", "10", null);
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "4", "1000"));

        manualMatch(invoice.id(), fx.poLineId(), fx.grnLineId(), "4");

        assertThat(openTypes(invoice.id())).isEmpty();
        assertThat(invoiceStatus(invoice.id())).isEqualTo("MATCHED");
    }

    @Test
    @DisplayName("Ghép tay vượt số lượng của dòng GRN đã chọn -> vẫn là QTY_VARIANCE")
    void manualMatch_aboveSelectedGrnLine_createsQtyVariance() throws Exception {
        Fixture fx = fixture("20", "10", null);
        receive(fx.poId(), fx.poLineId(), "10");
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "12", "1000"));

        manualMatch(invoice.id(), fx.poLineId(), fx.grnLineId(), "12");

        assertThat(openTypes(invoice.id())).contains("QTY_VARIANCE");
        assertThat(invoiceStatus(invoice.id())).isEqualTo("EXCEPTION");
    }

    @Test
    @DisplayName("Hóa đơn nhập không kèm PO, sau đó ghép tay đủ -> MISSING_PO cũ tự đóng và duyệt được")
    void manualMatch_closesObsoleteMissingPo() throws Exception {
        Fixture fx = fixture("10", "10", null);
        InvoiceResponse invoice = invoiceService.create(new CreateInvoiceRequest(
                fx.supplierId(), null, "1C26TST", "INV-" + suffix(), LocalDate.of(2026, 12, 10),
                CurrencyCode.VND, null, null, null, List.of(line(1, null, fx.itemCode(), "10", "1000"))));
        assertThat(openTypes(invoice.id())).containsExactly("MISSING_PO");

        MatchRef match = manualMatch(invoice.id(), fx.poLineId(), fx.grnLineId(), "10");

        assertThat(openTypes(invoice.id())).isEmpty();
        assertThat(invoiceStatus(invoice.id())).isEqualTo("MATCHED");
        assertThat(act(match.id(), "approve", match.version(), approver, "{\"comment\":\"ok\"}")
                .getResponse().getStatus()).isEqualTo(200);
    }

    // ------------------------------------------------------------------ FR-22: xử lý trọn vẹn

    @Test
    @DisplayName("Ghi nhận dung sai một lần -> đóng cả PRICE_VARIANCE lẫn AMOUNT_VARIANCE của dòng, rồi duyệt và ghi sổ được")
    void overrideTolerance_closesAllVarianceExceptionsOfTheLine() throws Exception {
        Fixture fx = fixture("10", "10", null);
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "10", "1300"));
        UUID matchId = UUID.fromString(runAuto(invoice.id()).get("match").get("id").asText());
        assertThat(openTypes(invoice.id())).containsExactlyInAnyOrder("PRICE_VARIANCE", "AMOUNT_VARIANCE");

        resolve(invoice.id(), "PRICE_VARIANCE", "OVERRIDE_TOLERANCE");

        assertThat(openTypes(invoice.id())).isEmpty();
        assertThat(jdbcTemplate.queryForList(
                "SELECT status FROM match_exception WHERE invoice_id = ?", String.class, invoice.id()))
                .containsOnly("WAIVED");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM audit_logs
                WHERE entity_type = 'MATCH' AND action = 'OVERRIDE_TOLERANCE' AND entity_id = ? AND before_data IS NOT NULL
                """, Long.class, matchId)).isEqualTo(1L);
        assertThat(act(matchId, "approve", version(matchId), approver, "{\"comment\":\"đã thống nhất giá\"}")
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(act(matchId, "post", version(matchId), poster, "{}").getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("Ghi nhận dung sai một dòng không đóng ngoại lệ của dòng khác hay loại khác")
    void overrideTolerance_keepsOtherLinesAndOtherTypesOpen() throws Exception {
        Fixture fx = fixture("20", "20", null);
        InvoiceResponse invoice = createInvoice(fx,
                line(1, fx.poLineId(), fx.itemCode(), "10", "1300"),
                new InvoiceLineRequest(2, fx.poLineId(), fx.itemCode(), "Hàng test",
                        new BigDecimal("10"), new BigDecimal("1200"), new BigDecimal("0.0800")));
        runAuto(invoice.id());
        assertThat(openTypes(invoice.id())).hasSize(5).contains("TAX_RATE_MISMATCH");

        UUID line1 = jdbcTemplate.queryForObject(
                "SELECT id FROM invoice_line WHERE invoice_id = ? AND line_no = 1", UUID.class, invoice.id());
        UUID exceptionId = jdbcTemplate.queryForObject("""
                SELECT id FROM match_exception WHERE invoice_line_id = ? AND exception_type = 'PRICE_VARIANCE'
                """, UUID.class, line1);
        resolveById(exceptionId, "OVERRIDE_TOLERANCE");

        assertThat(openTypes(invoice.id()))
                .containsExactlyInAnyOrder("PRICE_VARIANCE", "AMOUNT_VARIANCE", "TAX_RATE_MISMATCH");
    }

    @Test
    @DisplayName("Nhập kho bổ sung rồi đối chiếu lại -> ngoại lệ cũ không còn đúng được đóng, chỉ giữ ngoại lệ hiện hành")
    void rematch_closesObsoleteExceptionsAndKeepsCurrentOnes() throws Exception {
        Fixture fx = fixture("100", null, null);
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "12", "1000"));
        runAuto(invoice.id());
        assertThat(openTypes(invoice.id())).containsExactly("MISSING_GRN");

        receive(fx.poId(), fx.poLineId(), "10");
        runAuto(invoice.id());
        assertThat(openTypes(invoice.id())).containsExactly("QTY_VARIANCE");

        receive(fx.poId(), fx.poLineId(), "2");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT details ->> 'rematch_recommended' FROM match_exception
                WHERE invoice_id = ? AND status = 'OPEN'
                """, String.class, invoice.id())).isEqualTo("true");
        resolve(invoice.id(), "QTY_VARIANCE", "REMATCH");
        assertThat(openTypes(invoice.id())).isEmpty();
        assertThat(invoiceStatus(invoice.id())).isEqualTo("MATCHED");
    }

    // ------------------------------------------------------------------ FR-23: audit hóa đơn

    @Test
    @DisplayName("Đối chiếu, duyệt, ghi sổ -> mỗi lần đổi trạng thái hóa đơn có audit đúng trước/sau và người thực hiện")
    void invoiceLifecycle_isFullyAudited() throws Exception {
        Fixture fx = fixture("10", "10", null);
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "10", "1000"));
        MatchRef match = manualMatch(invoice.id(), fx.poLineId(), fx.grnLineId(), "10");
        act(match.id(), "approve", match.version(), approver, "{\"comment\":\"ok\"}");
        act(match.id(), "post", version(match.id()), poster, "{}");

        assertThat(invoiceAudit(invoice.id())).containsExactly(
                "CREATE:null>RECEIVED",
                "START_MATCHING:RECEIVED>MATCHING",
                "MARK_MATCHED:MATCHING>MATCHED",
                "APPROVE:MATCHED>APPROVED",
                "POST:APPROVED>POSTED");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT after_data ->> 'approved_by' FROM audit_logs
                WHERE entity_type = 'INVOICE' AND action = 'APPROVE' AND entity_id = ?
                """, String.class, invoice.id())).isEqualTo(userId(approver).toString());
    }

    @Test
    @DisplayName("Từ chối đối chiếu -> audit hóa đơn là REJECT, không còn nhãn REJECT_DUPLICATE")
    void rejectMatch_auditsInvoiceAsReject() throws Exception {
        Fixture fx = fixture("10", "10", null);
        InvoiceResponse invoice = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "10", "1000"));
        JsonNode match = runAuto(invoice.id()).get("match");
        act(UUID.fromString(match.get("id").asText()), "reject", match.get("version").asLong(), approver,
                "{\"reason\":\"sai\"}");

        assertThat(invoiceAudit(invoice.id()))
                .contains("REJECT:MATCHED>REJECTED")
                .noneMatch(row -> row.startsWith("REJECT_DUPLICATE"));
        assertThat(jdbcTemplate.queryForObject("""
                SELECT before_data ->> 'invoiceStatus' FROM audit_logs
                WHERE entity_type = 'INVOICE' AND action = 'AUTO_MATCH' AND entity_id = ?
                """, String.class, invoice.id())).isEqualTo("RECEIVED");
    }

    // ------------------------------------------------------------------ FR-05: nhóm hàng

    @Test
    @DisplayName("Chính sách NCC + nhóm hàng nới dung sai giá 50% -> chỉ dòng thuộc nhóm đó được chấp nhận")
    void categoryPolicy_appliesOnlyToMatchingCategory() throws Exception {
        String category = "CAT-" + suffix();
        Fixture inCategory = fixture("10", "10", category.toLowerCase());
        categoryPolicy(inCategory.supplierId(), category, "50.0000", "99999999.0000", true);
        InvoiceResponse accepted = createInvoice(inCategory, line(1, inCategory.poLineId(), inCategory.itemCode(), "10", "1300"));
        runAuto(accepted.id());
        assertThat(openTypes(accepted.id())).isEmpty();
        assertThat(invoiceStatus(accepted.id())).isEqualTo("MATCHED");

        Fixture otherCategory = fixture("10", "10", "KHAC");
        categoryPolicy(otherCategory.supplierId(), category, "50.0000", "99999999.0000", true);
        InvoiceResponse flagged = createInvoice(otherCategory, line(1, otherCategory.poLineId(), otherCategory.itemCode(), "10", "1300"));
        runAuto(flagged.id());
        assertThat(openTypes(flagged.id())).containsExactlyInAnyOrder("PRICE_VARIANCE", "AMOUNT_VARIANCE");
    }

    @Test
    @DisplayName("Nhóm hàng không bắt buộc GRN -> chạy tự động và ghép tay đều không đòi GRN")
    void categoryPolicy_withoutGrnRequirement_matchesWithoutGrn() throws Exception {
        String category = "DV-" + suffix();
        Fixture fx = fixture("10", null, category);
        categoryPolicy(fx.supplierId(), category, "0.0000", "0.0000", false);

        InvoiceResponse auto = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "5", "1000"));
        runAuto(auto.id());
        assertThat(invoiceStatus(auto.id())).isEqualTo("MATCHED");

        InvoiceResponse manual = createInvoice(fx, line(1, fx.poLineId(), fx.itemCode(), "5", "1000"));
        manualMatch(manual.id(), fx.poLineId(), null, "5");
        assertThat(openTypes(manual.id())).isEmpty();
        assertThat(invoiceStatus(manual.id())).isEqualTo("MATCHED");
    }

    @Test
    @DisplayName("item_category đi trọn vòng qua API tạo và xem PO")
    void itemCategory_isStoredAndReturnedByPurchaseOrderApi() throws Exception {
        Fixture fx = fixture("10", null, null);
        MvcResult created = perform("/api/purchase-orders", null, matcher, """
                {"po_number":"PO-CAT-%s","supplier_id":"%s","order_date":"2026-12-01","currency":"VND",
                 "lines":[{"line_no":1,"item_code":"A","item_category":" thiết bị ","ordered_qty":1,"unit_price":1,"vat_rate":0},
                          {"line_no":2,"item_code":"B","ordered_qty":1,"unit_price":1,"vat_rate":0}]}
                """.formatted(suffix(), fx.supplierId()));
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        assertThat(json(created).get("lines").get(0).get("item_category").asText()).isEqualTo("THIẾT BỊ");
        assertThat(json(created).get("lines").get(1).get("item_category").isNull()).isTrue();
    }

    // ------------------------------------------------------------------ tiện ích

    private record Fixture(UUID supplierId, UUID poId, UUID poLineId, UUID grnLineId, String itemCode) {
    }

    private record MatchRef(UUID id, long version) {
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

    private UUID receive(UUID poId, UUID poLineId, String qty) {
        return goodsReceiptService.create(new CreateGoodsReceiptRequest(
                "GRN-EXC-" + suffix(), poId, LocalDate.of(2026, 12, 2), null,
                List.of(new GoodsReceiptLineRequest(poLineId, new BigDecimal(qty), null))
        )).lines().get(0).id();
    }

    private void categoryPolicy(UUID supplierId, String category, String pricePct, String amountAbs, boolean requireGrn) {
        tolerancePolicyService.create(new TolerancePolicyRequest(
                "Cat-" + suffix(), supplierId, category, null, null,
                "0.0000", pricePct, amountAbs, requireGrn, false, true));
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

    private MatchRef manualMatch(UUID invoiceId, UUID poLineId, UUID grnLineId, String qty) throws Exception {
        UUID invoiceLineId = jdbcTemplate.queryForObject(
                "SELECT id FROM invoice_line WHERE invoice_id = ? AND line_no = 1", UUID.class, invoiceId);
        MvcResult result = perform("/api/matches", null, matcher, """
                {"invoice_id":"%s","allocations":[
                  {"invoice_line_id":"%s","po_line_id":"%s","grn_line_id":%s,"qty":"%s"}]}
                """.formatted(invoiceId, invoiceLineId, poLineId, grnLineId == null ? null : "\"" + grnLineId + "\"", qty));
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(201);
        return new MatchRef(UUID.fromString(json(result).get("id").asText()), json(result).get("version").asLong());
    }

    private void resolve(UUID invoiceId, String type, String action) throws Exception {
        resolveById(jdbcTemplate.queryForObject("""
                SELECT id FROM match_exception WHERE invoice_id = ? AND exception_type = ? AND status = 'OPEN'
                """, UUID.class, invoiceId, type), action);
    }

    private void resolveById(UUID exceptionId, String action) throws Exception {
        Long version = jdbcTemplate.queryForObject(
                "SELECT version FROM match_exception WHERE id = ?", Long.class, exceptionId);
        MvcResult result = perform("/api/exceptions/" + exceptionId + "/resolve", version, matcher,
                "{\"action\":\"" + action + "\",\"comment\":\"xử lý\"}");
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
    }

    private List<String> openTypes(UUID invoiceId) {
        return jdbcTemplate.queryForList("""
                SELECT exception_type FROM match_exception WHERE invoice_id = ? AND status = 'OPEN'
                """, String.class, invoiceId);
    }

    private List<String> invoiceAudit(UUID invoiceId) {
        return jdbcTemplate.queryForList("""
                SELECT action || ':' || COALESCE(before_data ->> 'status', 'null') || '>' || COALESCE(after_data ->> 'status', 'null')
                FROM audit_logs WHERE entity_type = 'INVOICE' AND entity_id = ? ORDER BY id
                """, String.class, invoiceId);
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

    private void assertCapacity(UUID poLineId, String reserved, String allocated) {
        CapacitySnapshot snapshot = capacityAllocationService.getSnapshot(poLineId);
        assertThat(snapshot.reservedQty()).isEqualByComparingTo(reserved);
        assertThat(snapshot.allocatedQty()).isEqualByComparingTo(allocated);
        assertThat(snapshot.reservedAmount()).isEqualByComparingTo(new BigDecimal(reserved).multiply(PRICE));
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

    private static UUID userId(Authentication auth) {
        return ((AuthenticatedUser) auth.getPrincipal()).id();
    }

    private static Authentication auth(String username, Role role) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), username, java.util.Set.of(role));
        return new UsernamePasswordAuthenticationToken(
                user, null, List.of(new SimpleGrantedAuthority("ROLE_" + role.name())));
    }
}
