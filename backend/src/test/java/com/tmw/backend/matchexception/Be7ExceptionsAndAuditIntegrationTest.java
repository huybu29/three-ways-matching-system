package com.tmw.backend.matchexception;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tmw.backend.audit.entity.AuditLog;
import com.tmw.backend.audit.repository.AuditLogRepository;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.goodsreceipt.dto.CreateGoodsReceiptRequest;
import com.tmw.backend.goodsreceipt.dto.GoodsReceiptLineRequest;
import com.tmw.backend.goodsreceipt.service.GoodsReceiptService;
import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.identity.domain.Role;
import com.tmw.backend.invoice.dto.CreateInvoiceRequest;
import com.tmw.backend.invoice.dto.InvoiceLineRequest;
import com.tmw.backend.invoice.dto.InvoiceResponse;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.invoice.service.InvoiceService;
import com.tmw.backend.masterdata.dto.TolerancePolicyRequest;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.masterdata.service.TolerancePolicyService;
import com.tmw.backend.matchexception.api.CreateMatchExceptionCommand;
import com.tmw.backend.matchexception.api.ExceptionDetailsStandard;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matchexception.repository.MatchExceptionRepository;
import com.tmw.backend.matchexception.service.ExceptionFactoryServiceImpl;
import com.tmw.backend.matching.dto.MatchRunResponse;
import com.tmw.backend.matching.service.MatchRunService;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;
import com.tmw.backend.testinfra.PostgresContainerBase;
@SpringBootTest
@AutoConfigureMockMvc
class Be7ExceptionsAndAuditIntegrationTest extends PostgresContainerBase {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ExceptionFactoryService exceptionFactoryService;
    @Autowired private MatchExceptionRepository matchExceptionRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private SupplierRepository supplierRepository;
    @Autowired private TolerancePolicyService tolerancePolicyService;
    @Autowired private PurchaseOrderService purchaseOrderService;
    @Autowired private GoodsReceiptService goodsReceiptService;
    @Autowired private InvoiceService invoiceService;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private MatchRunService matchRunService;

    @Test
    @DisplayName("1. GET /api/exceptions lọc status/type + cursor pagination + tồn tại partial index OPEN")
    void getExceptions_supportsFilterCursorAndPartialIndex() throws Exception {
        String indexDef = jdbcTemplate.queryForObject("""
                SELECT indexdef FROM pg_indexes
                WHERE tablename = 'match_exception'
                  AND indexname = 'idx_match_exception_open_created_id'
                """, String.class);
        assertThat(indexDef).contains("WHERE").contains("OPEN");

        UUID invId = UUID.randomUUID();
        List<CreateMatchExceptionCommand> batch = List.of(
                new CreateMatchExceptionCommand(invId, UUID.randomUUID(), null, null,
                        ExceptionType.PRICE_VARIANCE, "Price diff 1",
                        ExceptionDetailsStandard.varianceDetails("PRICE", new BigDecimal("100"), new BigDecimal("110"),
                                new BigDecimal("10"), new BigDecimal("10"), new BigDecimal("1"), null)),
                new CreateMatchExceptionCommand(invId, UUID.randomUUID(), null, null,
                        ExceptionType.PRICE_VARIANCE, "Price diff 2",
                        ExceptionDetailsStandard.varianceDetails("PRICE", new BigDecimal("200"), new BigDecimal("220"),
                                new BigDecimal("20"), new BigDecimal("10"), new BigDecimal("1"), null)),
                new CreateMatchExceptionCommand(invId, UUID.randomUUID(), null, null,
                        ExceptionType.PRICE_VARIANCE, "Price diff 3",
                        ExceptionDetailsStandard.varianceDetails("PRICE", new BigDecimal("300"), new BigDecimal("330"),
                                new BigDecimal("30"), new BigDecimal("10"), new BigDecimal("1"), null))
        );
        exceptionFactoryService.createBatchIdempotent(batch);

        MvcResult page1 = mockMvc.perform(get("/api/exceptions")
                        .with(authentication(matcherAuth()))
                        .param("status", "OPEN")
                        .param("type", "PRICE_VARIANCE")
                        .param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.hasNext").value(true))
                .andReturn();

        JsonNode body1 = objectMapper.readTree(page1.getResponse().getContentAsString());
        String nextCursor = body1.get("nextCursor").asText();
        String id1 = body1.get("items").get(0).get("id").asText();
        String id2 = body1.get("items").get(1).get("id").asText();

        MvcResult page2 = mockMvc.perform(get("/api/exceptions")
                        .with(authentication(matcherAuth()))
                        .param("status", "OPEN")
                        .param("type", "PRICE_VARIANCE")
                        .param("limit", "2")
                        .param("cursor", nextCursor))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body2 = objectMapper.readTree(page2.getResponse().getContentAsString());
        List<String> page2Ids = body2.get("items").findValuesAsText("id");
        assertThat(page2Ids).doesNotContain(id1, id2);
    }

    @Test
    @DisplayName("2. ExceptionFactoryService chuẩn hóa details (expected, actual, suggested_action) và ghi audit cho cả 7 loại")
    void createBatchIdempotent_normalizesAll7TypesAndWritesAuditLogs() {
        UUID invId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID poLineId = UUID.randomUUID();

        List<CreateMatchExceptionCommand> commands = List.of(
                new CreateMatchExceptionCommand(invId, UUID.randomUUID(), poLineId, null,
                        ExceptionType.PRICE_VARIANCE, "Sai giá",
                        ExceptionDetailsStandard.varianceDetails("PRICE", new BigDecimal("100"), new BigDecimal("115"),
                                new BigDecimal("15"), new BigDecimal("15"), new BigDecimal("2"), null)),
                new CreateMatchExceptionCommand(invId, UUID.randomUUID(), poLineId, null,
                        ExceptionType.QTY_VARIANCE, "Sai số lượng",
                        ExceptionDetailsStandard.varianceDetails("QUANTITY", new BigDecimal("10"), new BigDecimal("12"),
                                new BigDecimal("2"), new BigDecimal("20"), new BigDecimal("2"), null)),
                new CreateMatchExceptionCommand(invId, UUID.randomUUID(), poLineId, null,
                        ExceptionType.MISSING_GRN, "Thiếu GRN",
                        ExceptionDetailsStandard.missingGrnDetails(poId, poLineId, new BigDecimal("10"),
                                BigDecimal.ZERO, BigDecimal.ZERO)),
                new CreateMatchExceptionCommand(invId, UUID.randomUUID(), poLineId, null,
                        ExceptionType.CAPACITY_EXCEEDED, "Vượt hạn mức",
                        ExceptionDetailsStandard.capacityExceededDetails(poId, poLineId,
                                new BigDecimal("4"), new BigDecimal("6"),
                                new BigDecimal("400000"), new BigDecimal("600000"), "Over cap")),
                new CreateMatchExceptionCommand(invId, UUID.randomUUID(), poLineId, null,
                        ExceptionType.TAX_RATE_MISMATCH, "Lệch thuế suất VAT",
                        ExceptionDetailsStandard.taxMismatchDetails("vat_rate", "0.10", "0.08")),
                new CreateMatchExceptionCommand(invId, null, null, null,
                        ExceptionType.TAX_CODE_MISMATCH, "Lệch MST",
                        ExceptionDetailsStandard.taxMismatchDetails("supplier_tax_code", "0301234567", "0399999999")),
                new CreateMatchExceptionCommand(invId, UUID.randomUUID(), null, null,
                        ExceptionType.NO_CANDIDATE_PO, "Không có PO ứng viên",
                        ExceptionDetailsStandard.noCandidatePoDetails(UUID.randomUUID(), "1C26-001", "ITEM-NONE",
                                new BigDecimal("5")))
        );

        List<MatchExceptionDto> created = exceptionFactoryService.createBatchIdempotent(commands);
        assertThat(created).hasSize(7);

        for (MatchExceptionDto dto : created) {
            Map<String, Object> details = dto.details();
            assertThat(details).containsKeys("expected", "actual", "expected_value", "actual_value", "suggested_action");
            assertThat(details.get("expected")).isNotNull();
            assertThat(details.get("actual")).isNotNull();
            assertThat(String.valueOf(details.get("suggested_action"))).isNotBlank();

            List<AuditLog> logs = auditLogRepository
                    .findByEntityTypeAndEntityIdOrderByOccurredAtDesc("MATCH_EXCEPTION", dto.id());
            assertThat(logs).isNotEmpty();
            assertThat(logs.get(0).getAction()).isEqualTo("UPSERT_OPEN_EXCEPTION");
        }

        // autoCloseOpenExceptions -> WAIVED + audit
        int waivedCount = exceptionFactoryService.autoCloseOpenExceptions(invId, UUID.randomUUID(), "Đóng để test audit");
        assertThat(waivedCount).isEqualTo(7);
        for (MatchExceptionDto dto : created) {
            List<AuditLog> logs = auditLogRepository
                    .findByEntityTypeAndEntityIdOrderByOccurredAtDesc("MATCH_EXCEPTION", dto.id());
            assertThat(logs).extracting(AuditLog::getAction).contains("WAIVE_EXCEPTION");
        }
    }

    @Test
    @DisplayName("3. Audit đầy đủ Giai đoạn 3: auto-match, manual match, hủy match -> DISMISSED bởi SYSTEM kèm audit_logs")
    void stage3Operations_allEmitAuditLogsAndDismissBySystem() throws Exception {
        // --- A. Auto-match sạch -> AUTO_MATCH (INVOICE) + CREATE (MATCH) ---
        Supplier supplier = createSupplierWithPolicy(true, "2.0000", "1.0000", "1000.0000");
        PurchaseOrder poAuto = createPo(supplier.getId(), "ITEM-BE7-AUTO", "10.0000", "100000.0000");
        receiveGrn(poAuto, poAuto.getLines().get(0).getId(), "10.0000");
        InvoiceResponse invAuto = createInvoice(supplier.getId(), List.of(
                new InvoiceLineRequest(1, null, "ITEM-BE7-AUTO", "Auto audit",
                        new BigDecimal("10"), new BigDecimal("100000"), new BigDecimal("0.10"))
        ));

        MatchRunResponse autoResult = matchRunService.runAutoMatch(invAuto.id(), UUID.randomUUID());
        assertThat(autoResult.match()).isNotNull();

        assertThat(auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtDesc("INVOICE", invAuto.id()))
                .extracting(AuditLog::getAction)
                .contains("AUTO_MATCH");
        assertThat(auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtDesc("MATCH", autoResult.match().id()))
                .extracting(AuditLog::getAction)
                .contains("CREATE");

        // --- B. Manual match có sai lệch -> hủy -> exception DISMISSED bởi SYSTEM + audit đầy đủ ---
        PurchaseOrder poMan = createPo(supplier.getId(), "ITEM-BE7-MAN", "10.0000", "100000.0000");
        UUID poLineMan = poMan.getLines().get(0).getId();
        receiveGrn(poMan, poLineMan, "10.0000");
        InvoiceResponse invMan = createInvoice(supplier.getId(), List.of(
                new InvoiceLineRequest(1, null, "ITEM-BE7-MAN", "Manual audit + dismiss",
                        new BigDecimal("10"), new BigDecimal("110000"), new BigDecimal("0.10"))
        ));
        UUID invLineMan = invoiceRepository.findWithLinesById(invMan.id()).orElseThrow().getLines().get(0).getId();

        String createPayload = """
                {
                  "invoice_id": "%s",
                  "require_grn": false,
                  "allocations": [
                    {
                      "invoice_line_id": "%s",
                      "po_line_id": "%s",
                      "qty": "10.0000"
                    }
                  ]
                }
                """.formatted(invMan.id(), invLineMan, poLineMan);

        MvcResult createResult = mockMvc.perform(post("/api/matches")
                        .with(authentication(matcherAuth()))
                        .with(csrf())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
              
                .andExpect(status().isCreated())
                .andReturn();

        String createdEtag = createResult.getResponse().getHeader(HttpHeaders.ETAG);
        UUID matchId = UUID.fromString(
                objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asText()
        );

        var openForMatch = matchExceptionRepository.findAllByMatchIdAndStatus(matchId, ExceptionStatus.OPEN);
        assertThat(openForMatch).isNotEmpty();
        List<UUID> trackedExceptionIds = openForMatch.stream().map(e -> e.getId()).toList();

        mockMvc.perform(post("/api/matches/{matchId}/cancel", matchId)
                        .with(authentication(matcherAuth()))
                        .with(csrf())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header(HttpHeaders.IF_MATCH, createdEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"Hủy để kiểm thử audit BE-7\"}"))
                .andExpect(status().isOk());

        // Match audit: CREATE, PROPOSE_MATCH, CANCEL_MATCH, CANCEL (kèm before snapshot đúng)
        List<AuditLog> matchLogs = auditLogRepository
                .findByEntityTypeAndEntityIdOrderByOccurredAtDesc("MATCH", matchId);
        assertThat(matchLogs).extracting(AuditLog::getAction)
                .contains("CREATE", "PROPOSE_MATCH", "CANCEL_MATCH", "CANCEL");

        AuditLog cancelLog = matchLogs.stream()
                .filter(l -> "CANCEL".equals(l.getAction()))
                .findFirst()
                .orElseThrow();
        assertThat(cancelLog.getBeforeData())
                .containsEntry("status", "PROPOSED")
                .containsEntry("allocationState", "RESERVED");

        // Exception DISMISSED bởi SYSTEM_ACTOR_ID + audit DISMISS_EXCEPTION
        var dismissed = matchExceptionRepository.findAllByMatchIdAndStatus(matchId, ExceptionStatus.DISMISSED);
        assertThat(dismissed).hasSize(trackedExceptionIds.size());
        assertThat(dismissed).allSatisfy(ex ->
                assertThat(ex.getResolvedBy()).isEqualTo(ExceptionFactoryServiceImpl.SYSTEM_ACTOR_ID)
        );

        for (UUID exId : trackedExceptionIds) {
            List<AuditLog> exLogs = auditLogRepository
                    .findByEntityTypeAndEntityIdOrderByOccurredAtDesc("MATCH_EXCEPTION", exId);
            assertThat(exLogs).extracting(AuditLog::getAction)
                    .contains("UPSERT_OPEN_EXCEPTION", "DISMISS_EXCEPTION");

            AuditLog dismissLog = exLogs.stream()
                    .filter(l -> "DISMISS_EXCEPTION".equals(l.getAction()))
                    .findFirst()
                    .orElseThrow();
            assertThat(dismissLog.getActorId()).isEqualTo(ExceptionFactoryServiceImpl.SYSTEM_ACTOR_ID);
            assertThat(dismissLog.getActorRoles()).containsExactly("SYSTEM");
            assertThat(dismissLog.getBeforeData()).containsEntry("status", "OPEN");
            assertThat(dismissLog.getAfterData()).containsEntry("status", "DISMISSED");
        }
    }

    // ==================== Helpers ====================

    private static Authentication matcherAuth() {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), "matcher_be7", Set.of(Role.MATCHER));
        return new UsernamePasswordAuthenticationToken(
                user, null, List.of(new SimpleGrantedAuthority("ROLE_MATCHER"))
        );
    }

    private Supplier createSupplierWithPolicy(boolean requireGrn, String qtyTol, String priceTol, String amtTol) {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        String tax = "04" + String.format("%08d", Math.abs(UUID.randomUUID().hashCode()) % 100_000_000);
        Supplier supplier = supplierRepository.save(new Supplier("SUP-B7-" + tag, "NCC " + tag, tax, "TP. HCM"));
        tolerancePolicyService.create(new TolerancePolicyRequest(
                "Policy-B7-" + tag,
                supplier.getId(),
                null,
                null,
                null,
                qtyTol,
                priceTol,
                amtTol,
                requireGrn,
                false,
                true
        ));
        return supplier;
    }

    private PurchaseOrder createPo(UUID supplierId, String itemCode, String qty, String unitPrice) {
        String poNo = "PO-B7-" + UUID.randomUUID().toString().substring(0, 6);
        PurchaseOrder po = new PurchaseOrder(poNo, supplierId, LocalDate.of(2026, 11, 1),
                com.tmw.backend.purchaseorder.CurrencyCode.VND);
        po.addLine(new PurchaseOrderLine(1, itemCode, "Hàng " + itemCode,
                new BigDecimal(qty), new BigDecimal(unitPrice), new BigDecimal("0.1000")));
        return purchaseOrderService.createOrder(po);
    }

    private void receiveGrn(PurchaseOrder po, UUID poLineId, String qty) {
        String grnNo = "GRN-B7-" + UUID.randomUUID().toString().substring(0, 6);
        goodsReceiptService.create(new CreateGoodsReceiptRequest(
                grnNo, po.getId(), LocalDate.of(2026, 11, 3), "Nhập kho test BE-7",
                List.of(new GoodsReceiptLineRequest(poLineId, new BigDecimal(qty), null))
        ));
    }

    private InvoiceResponse createInvoice(UUID supplierId, List<InvoiceLineRequest> lines) {
        BigDecimal subtotal = lines.stream()
                .map(l -> l.qty().multiply(l.unitPrice()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal vat = subtotal.multiply(new BigDecimal("0.10"));
        BigDecimal total = subtotal.add(vat);
        return invoiceService.create(new CreateInvoiceRequest(
                supplierId, null, "1C26TB7",
                "INV-" + UUID.randomUUID().toString().substring(0, 8),
                LocalDate.of(2026, 11, 15),
                CurrencyCode.VND,
                subtotal, vat, total, lines
        ));
    }
}