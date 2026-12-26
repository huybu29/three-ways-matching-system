package com.tmw.backend.report;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.tmw.backend.approval.api.ApprovalDecisionCommand;
import com.tmw.backend.approval.api.ApprovalService;
import com.tmw.backend.audit.entity.AuditLog;
import com.tmw.backend.audit.repository.AuditLogRepository;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.goodsreceipt.dto.CreateGoodsReceiptRequest;
import com.tmw.backend.goodsreceipt.dto.GoodsReceiptLineRequest;
import com.tmw.backend.goodsreceipt.service.GoodsReceiptService;
import com.tmw.backend.identity.domain.AppUser;
import com.tmw.backend.identity.domain.AppUserRepository;
import com.tmw.backend.identity.domain.Role;
import com.tmw.backend.invoice.dto.CreateInvoiceRequest;
import com.tmw.backend.invoice.dto.InvoiceLineRequest;
import com.tmw.backend.invoice.dto.InvoiceResponse;
import com.tmw.backend.invoice.service.InvoiceService;
import com.tmw.backend.masterdata.dto.TolerancePolicyRequest;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.masterdata.service.TolerancePolicyService;
import com.tmw.backend.matching.dto.MatchRunResponse;
import com.tmw.backend.matching.service.MatchRunService;
import com.tmw.backend.posting.api.PostMatchCommand;
import com.tmw.backend.posting.api.PostingService;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;
import com.tmw.backend.testinfra.PostgresContainerBase;
import com.tmw.backend.testinfra.TestFixtures;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@SpringBootTest
@AutoConfigureMockMvc
class VatInputReportAndAuditQueryIntegrationTest extends PostgresContainerBase {

    @Autowired private MockMvc mockMvc;
    @Autowired private SupplierRepository supplierRepository;
    @Autowired private TolerancePolicyService tolerancePolicyService;
    @Autowired private PurchaseOrderService purchaseOrderService;
    @Autowired private GoodsReceiptService goodsReceiptService;
    @Autowired private InvoiceService invoiceService;
    @Autowired private MatchRunService matchRunService;
    @Autowired private ApprovalService approvalService;
    @Autowired private PostingService postingService;
    @Autowired private AppUserRepository appUserRepository;
    @Autowired private AuditLogRepository auditLogRepository;

    @Test
    @WithMockUser(roles = "AUDITOR")
    void shouldReturnEmptyReportForPeriodWithoutPostedInvoicesAndAccurateMultiRateVatForPostedPeriod() throws Exception {
        // 1. Kỳ trống -> invoice_count = 0, total_vat = 0, rows = []
        mockMvc.perform(get("/api/reports/vat-input").param("period", "2021-02"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period", is("2021-02")))
                .andExpect(jsonPath("$.invoice_count", is(0)))
                .andExpect(jsonPath("$.total_before_tax", is(0.0)))
                .andExpect(jsonPath("$.total_vat", is(0.0)))
                .andExpect(jsonPath("$.rows", hasSize(0)));

        // 2. Tạo hóa đơn có 2 dòng với 2 thuế suất khác nhau (8% và 10%) ở tháng 2026-06 và POST
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Supplier supplier = supplierRepository.saveAndFlush(TestFixtures.supplier().build());
        tolerancePolicyService.create(new TolerancePolicyRequest(
                "VAT-Pol-" + suffix, supplier.getId(), null, null, null,
                "0.0000", "0.0000", "0.0000", true, false, true
        ));

        PurchaseOrder po = new PurchaseOrder(
                "PO-VAT-" + suffix, supplier.getId(), LocalDate.of(2026, 6, 1),
                com.tmw.backend.purchaseorder.CurrencyCode.VND
        );
        po.addLine(new PurchaseOrderLine(1, "VAT-ITEM-8", "Hàng VAT 8%",
                new BigDecimal("10.0000"), new BigDecimal("100000.0000"), new BigDecimal("0.0800")));
        po.addLine(new PurchaseOrderLine(2, "VAT-ITEM-10", "Hàng VAT 10%",
                new BigDecimal("5.0000"), new BigDecimal("200000.0000"), new BigDecimal("0.1000")));
        po = purchaseOrderService.createOrder(po);

        UUID poLine1 = po.getLines().get(0).getId();
        UUID poLine2 = po.getLines().get(1).getId();

        goodsReceiptService.create(new CreateGoodsReceiptRequest(
                "GRN-VAT-" + suffix, po.getId(), LocalDate.of(2026, 6, 2), "GRN VAT test",
                List.of(
                        new GoodsReceiptLineRequest(poLine1, new BigDecimal("10.0000"), null),
                        new GoodsReceiptLineRequest(poLine2, new BigDecimal("5.0000"), null)
                )
        ));

        // Dòng 1: 1,000,000 * 8% = 80,000; Dòng 2: 1,000,000 * 10% = 100,000 -> Tổng trước thuế 2,000,000; VAT 180,000
        InvoiceResponse inv = invoiceService.create(new CreateInvoiceRequest(
                supplier.getId(), po.getId(), "1C26TVT", "VAT-" + suffix,
                LocalDate.of(2026, 6, 15), CurrencyCode.VND,
                new BigDecimal("2000000.0000"), new BigDecimal("180000.0000"), new BigDecimal("2180000.0000"),
                List.of(
                        new InvoiceLineRequest(1, poLine1, "VAT-ITEM-8", "Hàng 8%",
                                new BigDecimal("10.0000"), new BigDecimal("100000.0000"), new BigDecimal("0.0800")),
                        new InvoiceLineRequest(2, poLine2, "VAT-ITEM-10", "Hàng 10%",
                                new BigDecimal("5.0000"), new BigDecimal("200000.0000"), new BigDecimal("0.1000"))
                )
        ));

        UUID matcherId = UUID.randomUUID();
        UUID approverId = UUID.randomUUID();
        UUID posterId = UUID.randomUUID();

        MatchRunResponse run = matchRunService.runAutoMatch(inv.id(), matcherId);
        bindIfMatch(run.match().version());
        try {
            var approved = approvalService.approveMatch(new ApprovalDecisionCommand(run.match().id(), approverId, "OK"));
            bindIfMatch(approved.version());
            postingService.postMatch(new PostMatchCommand(run.match().id(), posterId, LocalDate.of(2026, 6, 20), "Post VAT"));
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }

        // 3. Kiểm tra báo cáo theo tháng (2026-06) và theo quý (2026-Q2)
        mockMvc.perform(get("/api/reports/vat-input").param("period", "2026-06"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoice_count", is(1)))
                .andExpect(jsonPath("$.total_before_tax", is(2000000.0)))
                .andExpect(jsonPath("$.total_vat", is(180000.0)))
                .andExpect(jsonPath("$.rows", hasSize(2)))
                .andExpect(jsonPath("$.rows[0].vat_rate", is(0.08)))
                .andExpect(jsonPath("$.rows[0].vat_amount", is(80000.0)))
                .andExpect(jsonPath("$.rows[1].vat_rate", is(0.1)))
                .andExpect(jsonPath("$.rows[1].vat_amount", is(100000.0)));

        mockMvc.perform(get("/api/reports/vat-input").param("period", "2026-Q2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoice_count", is(1)))
                .andExpect(jsonPath("$.total_vat", is(180000.0)));

        // 4. Kiểm tra tra cứu audit logs + lỗi 422 khi sai cursor
        mockMvc.perform(get("/api/audit-logs")
                        .param("entity_type", "MATCH")
                        .param("entity_id", run.match().id().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(3)));

        mockMvc.perform(get("/api/audit-logs").param("cursor", "invalid-cursor"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code", is("VALIDATION_ERROR")));
    }

    @Test
    @WithMockUser(roles = "AUDITOR")
    void auditQuery_returnsActorUsernameAndFiltersByIt() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        AppUser first = appUserRepository.saveAndFlush(user("kt-mot-" + suffix));
        AppUser second = appUserRepository.saveAndFlush(user("kt-hai-" + suffix));
        UUID entityId = UUID.randomUUID();
        writeLog(entityId, first.getId(), "CREATE");
        writeLog(entityId, second.getId(), "UPDATE");
        writeLog(entityId, null, "SYSTEM_UPDATE");
        writeLog(entityId, UUID.randomUUID(), "DELETED_USER_UPDATE");

        mockMvc.perform(get("/api/audit-logs").param("entity_id", entityId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(4)))
                .andExpect(jsonPath("$.data[0].actor_username", nullValue()))
                .andExpect(jsonPath("$.data[1].actor_username", nullValue()))
                .andExpect(jsonPath("$.data[2].actor_username", is(second.getUsername())))
                .andExpect(jsonPath("$.data[3].actor_username", is(first.getUsername())));

        mockMvc.perform(get("/api/audit-logs").param("actor_username", " " + first.getUsername() + " "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].actor_id", is(first.getId().toString())));

        // Tên không tồn tại phải ra danh sách trống, không được bỏ qua bộ lọc
        mockMvc.perform(get("/api/audit-logs").param("actor_username", "khong-co-" + suffix))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
    }

    private static AppUser user(String username) {
        return AppUser.builder().username(username).passwordHash("x").roles(Set.of(Role.MATCHER)).build();
    }

    private void writeLog(UUID entityId, UUID actorId, String action) {
        auditLogRepository.save(AuditLog.builder()
                .actorId(actorId).action(action).entityType("SUPPLIER").entityId(entityId).build());
    }

    private static void bindIfMatch(long version) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("com.tmw.backend.common.etag.IfMatchContext.EXPECTED_VERSION", version);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
}
