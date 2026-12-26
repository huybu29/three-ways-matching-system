package com.tmw.backend.invoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.allocation.api.CapacitySnapshot;
import com.tmw.backend.audit.repository.AuditLogRepository;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.identity.domain.AppUser;
import com.tmw.backend.identity.domain.Role;
import com.tmw.backend.identity.security.JwtTokenProvider;
import com.tmw.backend.invoice.api.InvoiceLifecycleApi;
import com.tmw.backend.invoice.api.InvoiceLifecycleSnapshot;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.purchaseorder.CurrencyCode;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("test")
class GoodsReceiptAndInvoiceIntegrationTest {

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
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private SupplierRepository supplierRepository;

    @Autowired
    private PurchaseOrderService purchaseOrderService;

    @Autowired
    private CapacityAllocationService capacityAllocationService;

    @Autowired
    private InvoiceLifecycleApi invoiceLifecycleApi;

    @Autowired
    private AuditLogRepository auditLogRepository;

    private String matcherToken;
    private UUID userId;

    @BeforeEach
    void setUp() {
        userId = UUID.fromString("11111111-1111-1111-1111-000000000044");
        AppUser user = AppUser.builder()
                .username("matcher_be4")
                .passwordHash("unused-test-hash")
                .roles(Set.of(Role.ADMIN, Role.MATCHER))
                .build();
        ReflectionTestUtils.setField(user, "id", userId);
        matcherToken = "Bearer " + jwtTokenProvider.generateToken(user);
    }

    @Test
    @DisplayName("POST & GET /api/goods-receipts: kiểm tra dòng GRN thuộc PO và gọi addReceived của BE-3 trong cùng transaction")
    void createAndListGoodsReceipts_validatesPoLineAndUpdatesCapacity() throws Exception {
        Supplier supplier = supplierRepository.save(new Supplier(
                "SUP-GRN-" + UUID.randomUUID().toString().substring(0, 6),
                "NCC Kho Vận",
                "0107776661",
                "TP. HCM"
        ));

        PurchaseOrder po1 = createSamplePo(supplier.getId(), "PO-GRN-A-" + UUID.randomUUID().toString().substring(0, 5));
        PurchaseOrder po2 = createSamplePo(supplier.getId(), "PO-GRN-B-" + UUID.randomUUID().toString().substring(0, 5));

        UUID po1LineId = po1.getLines().get(0).getId();
        UUID po2LineId = po2.getLines().get(0).getId();

        // 1. Dòng GRN trỏ sang PO khác -> 422 VALIDATION_ERROR và không cộng received_qty
        String invalidGrnPayload = """
                {
                  "grn_number": "GRN-ERR-%s",
                  "purchase_order_id": "%s",
                  "received_date": "2026-11-10",
                  "lines": [
                    { "po_line_id": "%s", "received_qty": 10 }
                  ]
                }
                """.formatted(UUID.randomUUID().toString().substring(0, 6), po1.getId(), po2LineId);

        mockMvc.perform(post("/api/goods-receipts")
                        .header(HttpHeaders.AUTHORIZATION, matcherToken)
                        .header("Idempotency-Key", "idem-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidGrnPayload))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(capacityAllocationService.getSnapshot(po2LineId).receivedQty())
                .isEqualByComparingTo("0.0000");

        // 2. Tạo GRN hợp lệ cho PO 1 (nhận 30/100) -> cộng dồn received_qty = 30
        String grnNumber = ("GRN-OK-" + UUID.randomUUID().toString().substring(0, 6))
                .toUpperCase(Locale.ROOT);
        String validGrnPayload = """
                {
                  "grn_number": "%s",
                  "purchase_order_id": "%s",
                  "received_date": "2026-11-10",
                  "notes": "Nhập kho đợt 1",
                  "lines": [
                    { "po_line_id": "%s", "received_qty": 30 }
                  ]
                }
                """.formatted(grnNumber, po1.getId(), po1LineId);

        mockMvc.perform(post("/api/goods-receipts")
                        .header(HttpHeaders.AUTHORIZATION, matcherToken)
                        .header("Idempotency-Key", "idem-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validGrnPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.grn_number").value(grnNumber.toUpperCase()));

        CapacitySnapshot capAfter = capacityAllocationService.getSnapshot(po1LineId);
        assertThat(capAfter.receivedQty()).isEqualByComparingTo("30.0000");
        assertThat(capAfter.receivedAmount()).isEqualByComparingTo("300000.0000");

        // 3. GET /api/goods-receipts lọc theo purchase_order_id
        mockMvc.perform(get("/api/goods-receipts")
                        .header(HttpHeaders.AUTHORIZATION, matcherToken)
                        .param("purchase_order_id", po1.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].grn_number").value(grnNumber.toUpperCase()));
    }

    @Test
    @DisplayName("POST /api/invoices: kiểm tra tính lại tiền (lệch -> 422) và trùng MST + ký hiệu + số hóa đơn (-> 409 + ghi audit)")
    void createInvoice_validatesTotalsAndAuditsDuplicate() throws Exception {
        Supplier supplier = supplierRepository.save(new Supplier(
                "SUP-INV-" + UUID.randomUUID().toString().substring(0, 6),
                "NCC Hóa Đơn",
                "0308889991",
                "TP. HCM"
        ));

        // 1. Lệch tổng tiền vượt ngưỡng làm tròn -> 422 VALIDATION_ERROR
        String badTotalsPayload = """
                {
                  "supplier_id": "%s",
                  "invoice_series": "1C26TAA",
                  "invoice_number": "0001001",
                  "issue_date": "2026-11-12",
                  "subtotal": 1000000,
                  "vat_amount": 100000,
                  "total": 1500000,
                  "lines": [
                    { "line_no": 1, "item_code": "ITEM-01", "qty": 10, "unit_price": 100000, "vat_rate": 0.10 }
                  ]
                }
                """.formatted(supplier.getId());

        mockMvc.perform(post("/api/invoices")
                        .header(HttpHeaders.AUTHORIZATION, matcherToken)
                        .header("Idempotency-Key", "idem-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badTotalsPayload))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // 2. Hóa đơn hợp lệ -> 201 Created kèm ETag
        String validPayload = """
                {
                  "supplier_id": "%s",
                  "invoice_series": "1C26TAA",
                  "invoice_number": "0001002",
                  "issue_date": "2026-11-12",
                  "subtotal": 1000000,
                  "vat_amount": 100000,
                  "total": 1100000,
                  "lines": [
                    { "line_no": 1, "item_code": "ITEM-01", "qty": 10, "unit_price": 100000, "vat_rate": 0.10 }
                  ]
                }
                """.formatted(supplier.getId());

        mockMvc.perform(post("/api/invoices")
                        .header(HttpHeaders.AUTHORIZATION, matcherToken)
                        .header("Idempotency-Key", "idem-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andExpect(jsonPath("$.total").value(1100000));

        long auditCountBeforeDuplicate = auditLogRepository.count();

        // 3. Gửi lại hóa đơn trùng MST + ký hiệu + số hóa đơn với Idempotency-Key mới -> 409 DUPLICATE_INVOICE & vẫn ghi AuditLog
        mockMvc.perform(post("/api/invoices")
                        .header(HttpHeaders.AUTHORIZATION, matcherToken)
                        .header("Idempotency-Key", "idem-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_INVOICE"));

        // 1 bản ghi REJECT_DUPLICATE trên hóa đơn gốc + 1 bản ghi tạo ngoại lệ DUPLICATE_INVOICE
        assertThat(auditLogRepository.count()).isEqualTo(auditCountBeforeDuplicate + 2);
    }

    @Test
    @DisplayName("GET /api/invoices (filter/cursor), GET by ID (ETag), POST /void (If-Match & chặn POSTED) & InvoiceLifecycleApi")
    void invoiceQueryVoidAndLifecycleStateMachine() throws Exception {
        Supplier supplier = supplierRepository.save(new Supplier(
                "SUP-LC-" + UUID.randomUUID().toString().substring(0, 6),
                "NCC Lifecycle",
                "0305554441",
                "TP. HCM"
        ));

        // Tạo 2 hóa đơn
        UUID inv1Id = createInvoiceViaApi(supplier.getId(), "1C26TBB", "20001", "2026-11-15");
        UUID inv2Id = createInvoiceViaApi(supplier.getId(), "1C26TBB", "20002", "2026-11-20");

        // 1. GET /api/invoices với filter + limit = 1 để kiểm tra cursor pagination
        MvcResult page1 = mockMvc.perform(get("/api/invoices")
                        .header(HttpHeaders.AUTHORIZATION, matcherToken)
                        .param("supplier_id", supplier.getId().toString())
                        .param("status", "RECEIVED")
                        .param("issue_date_from", "2026-11-01")
                        .param("issue_date_to", "2026-11-30")
                        .param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(inv2Id.toString()))
                .andExpect(jsonPath("$.meta.has_next").value(true))
                .andReturn();

        JsonNode page1Json = objectMapper.readTree(page1.getResponse().getContentAsString());
        String nextCursor = page1Json.get("meta").get("next_cursor").asText();

        mockMvc.perform(get("/api/invoices")
                        .header(HttpHeaders.AUTHORIZATION, matcherToken)
                        .param("supplier_id", supplier.getId().toString())
                        .param("cursor", nextCursor)
                        .param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(inv1Id.toString()))
                .andExpect(jsonPath("$.meta.has_next").value(false));

        // 2. GET /api/invoices/{id} lấy ETag và thực hiện VOID qua If-Match
        MvcResult getInv1 = mockMvc.perform(get("/api/invoices/{id}", inv1Id)
                        .header(HttpHeaders.AUTHORIZATION, matcherToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andReturn();
        String etag1 = getInv1.getResponse().getHeader(HttpHeaders.ETAG);

        // Thiếu If-Match -> 428
        mockMvc.perform(post("/api/invoices/{id}/void", inv1Id)
                        .header(HttpHeaders.AUTHORIZATION, matcherToken)
                        .header("Idempotency-Key", "idem-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reason":"Nhập nhầm hóa đơn"}
                                """))
                .andExpect(status().isPreconditionRequired());

        // Đúng If-Match -> 200 VOID + ETag "1"
        mockMvc.perform(post("/api/invoices/{id}/void", inv1Id)
                        .header(HttpHeaders.AUTHORIZATION, matcherToken)
                        .header("Idempotency-Key", "idem-" + UUID.randomUUID())
                        .header(HttpHeaders.IF_MATCH, etag1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reason":"Nhập nhầm hóa đơn"}
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(jsonPath("$.status").value("VOID"));

        // 3. Kiểm tra luồng chuyển trạng thái InvoiceLifecycleApi trên inv2:
        // RECEIVED -> MATCHING -> MATCHED -> APPROVED -> POSTED
        InvoiceLifecycleSnapshot s1 = invoiceLifecycleApi.markMatching(inv2Id);
        assertThat(s1.status()).isEqualTo(InvoiceStatus.MATCHING);

        InvoiceLifecycleSnapshot s2 = invoiceLifecycleApi.markMatched(inv2Id);
        assertThat(s2.status()).isEqualTo(InvoiceStatus.MATCHED);

        UUID approverId = UUID.randomUUID();
        InvoiceLifecycleSnapshot s3 = invoiceLifecycleApi.markApproved(inv2Id, approverId, "Khớp chứng từ");
        assertThat(s3.status()).isEqualTo(InvoiceStatus.APPROVED);
        assertThat(s3.approvedBy()).isEqualTo(approverId);

        UUID posterId = UUID.randomUUID();
        InvoiceLifecycleSnapshot s4 = invoiceLifecycleApi.markPosted(inv2Id, posterId);
        assertThat(s4.status()).isEqualTo(InvoiceStatus.POSTED);
        assertThat(s4.postedBy()).isEqualTo(posterId);

        // 4. Hóa đơn đã POSTED -> gọi /void phải trả 409 INVALID_STATE_TRANSITION
        mockMvc.perform(post("/api/invoices/{id}/void", inv2Id)
                        .header(HttpHeaders.AUTHORIZATION, matcherToken)
                        .header("Idempotency-Key", "idem-" + UUID.randomUUID())
                        .header(HttpHeaders.IF_MATCH, "\"" + s4.version() + "\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reason":"Thử hủy sau khi hạch toán"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));

        // 5. Chuyển trạng thái sai qua InvoiceLifecycleApi -> INVALID_STATE_TRANSITION
        assertThatThrownBy(() -> invoiceLifecycleApi.resetToReceived(inv2Id))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    private PurchaseOrder createSamplePo(UUID supplierId, String poNumber) {
        PurchaseOrder po = new PurchaseOrder(poNumber, supplierId, LocalDate.of(2026, 11, 1), CurrencyCode.VND);
        po.addLine(new PurchaseOrderLine(
                1, "ITEM-01", "Hàng mẫu",
                new BigDecimal("100.0000"), new BigDecimal("10000.0000"), new BigDecimal("0.1000")
        ));
        return purchaseOrderService.createOrder(po);
    }

    private UUID createInvoiceViaApi(UUID supplierId, String series, String number, String issueDate) throws Exception {
        String payload = """
                {
                  "supplier_id": "%s",
                  "invoice_series": "%s",
                  "invoice_number": "%s",
                  "issue_date": "%s",
                  "lines": [
                    { "line_no": 1, "item_code": "ITEM-01", "qty": 10, "unit_price": 10000, "vat_rate": 0.10 }
                  ]
                }
                """.formatted(supplierId, series, number, issueDate);

        MvcResult res = mockMvc.perform(post("/api/invoices")
                        .header(HttpHeaders.AUTHORIZATION, matcherToken)
                        .header("Idempotency-Key", "idem-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andReturn();

        return UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asText());
    }
}