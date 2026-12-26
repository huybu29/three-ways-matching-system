package com.tmw.backend.matching;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.approval.service.ApprovalPreconditionChecker;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.goodsreceipt.dto.CreateGoodsReceiptRequest;
import com.tmw.backend.goodsreceipt.dto.GoodsReceiptLineRequest;
import com.tmw.backend.goodsreceipt.service.GoodsReceiptService;
import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.identity.domain.Role;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.invoice.dto.CreateInvoiceRequest;
import com.tmw.backend.invoice.dto.InvoiceLineRequest;
import com.tmw.backend.invoice.dto.InvoiceResponse;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.invoice.service.InvoiceService;
import com.tmw.backend.masterdata.dto.TolerancePolicyRequest;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.masterdata.service.TolerancePolicyService;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.repository.MatchExceptionRepository;
import com.tmw.backend.matching.api.AllocationState;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.matching.entity.Match;
import com.tmw.backend.matching.repository.MatchProposalRepository;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;
import com.tmw.backend.testinfra.PostgresContainerBase;

@SpringBootTest
class ManualMatchIntegrationTest extends PostgresContainerBase {

    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
    }

    @Autowired private ObjectMapper objectMapper;
    @Autowired private SupplierRepository supplierRepository;
    @Autowired private TolerancePolicyService tolerancePolicyService;
    @Autowired private PurchaseOrderService purchaseOrderService;
    @Autowired private GoodsReceiptService goodsReceiptService;
    @Autowired private InvoiceService invoiceService;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private CapacityAllocationService capacityAllocationService;
    @Autowired private MatchProposalRepository matchProposalRepository;
    @Autowired private MatchExceptionRepository matchExceptionRepository;
    @Autowired private ApprovalPreconditionChecker approvalPreconditionChecker;

    @Test
    @DisplayName("1. Tạo manual match thành công -> 201 + ETag, source=MANUAL, GET list/detail khớp, giữ hạn mức & MATCHED")
    void createManualMatch_succeedsAndSupportsListAndDetail() throws Exception {
        Supplier supplier = createSupplierWithPolicy(false, "2.0000", "1.0000", "1000.0000");
        PurchaseOrder po = createPo(supplier.getId(), "ITEM-MAN-OK", "10.0000", "100000.0000");
        UUID poLineId = po.getLines().get(0).getId();

        InvoiceResponse inv = createInvoice(supplier.getId(), List.of(
                new InvoiceLineRequest(1, null, "ITEM-MAN-OK", "Hàng manual ok",
                        new BigDecimal("10"), new BigDecimal("100000"), new BigDecimal("0.10"))
        ));
        UUID invLineId = invoiceRepository.findWithLinesById(inv.id()).orElseThrow().getLines().get(0).getId();

        String payload = """
                {
                  "invoice_id": "%s",
                  "require_grn": false,
                  "allocations": [
                    {
                      "invoice_line_id": "%s",
                      "po_line_id": "%s",
                      "qty": "10.0000",
                      "amount": "1000000.0000"
                    }
                  ]
                }
                """.formatted(inv.id(), invLineId, poLineId);

        MvcResult createResult = mockMvc.perform(post("/api/matches")
                        .with(authentication(matcherAuth()))
                        .with(csrf())
                        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(header().exists(HttpHeaders.ETAG))
                .andExpect(jsonPath("$.source").value("MANUAL"))
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.allocationState").value("RESERVED"))
                .andExpect(jsonPath("$.lineCount").value(1))
                .andReturn();

        String createdEtag = createResult.getResponse().getHeader(HttpHeaders.ETAG);
        JsonNode createdBody = objectMapper.readTree(createResult.getResponse().getContentAsString());
        UUID matchId = UUID.fromString(createdBody.get("id").asText());
        assertThat(new BigDecimal(createdBody.get("totalMatchedAmount").asText()))
                .isEqualByComparingTo("1000000.0000");

        // GET /api/matches (lọc status, invoice_id, limit)
        mockMvc.perform(get("/api/matches")
                        .with(authentication(matcherAuth()))
                        .param("status", "PROPOSED")
                        .param("invoice_id", inv.id().toString())
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(matchId.toString()));

        // GET /api/matches/{matchId} kèm ETag
        mockMvc.perform(get("/api/matches/{matchId}", matchId)
                        .with(authentication(matcherAuth())))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, createdEtag))
                .andExpect(jsonPath("$.id").value(matchId.toString()));

        // Kiểm tra DB: PO line reserved, invoice MATCHED, matched_qty = 10
        assertThat(capacityAllocationService.getSnapshot(poLineId).reservedQty())
                .isEqualByComparingTo("10.0000");
        assertThat(capacityAllocationService.getSnapshot(poLineId).reservedAmount())
                .isEqualByComparingTo("1000000.0000");

        Invoice reloaded = invoiceRepository.findWithLinesById(inv.id()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(InvoiceStatus.MATCHED);
        assertThat(reloaded.getLines().get(0).getMatchedQty()).isEqualByComparingTo("10.0000");
    }

    @Test
    @DisplayName("2. Vượt hạn mức -> 409 ALLOCATION_CAPACITY_EXCEEDED kèm capacity snapshot, rollback toàn bộ")
    void createManualMatch_overCapacity_returns409WithCapacitySnapshot() throws Exception {
        Supplier supplier = createSupplierWithPolicy(false, "2.0000", "1.0000", "1000.0000");
        PurchaseOrder po = createPo(supplier.getId(), "ITEM-MAN-CAP", "10.0000", "100000.0000");
        UUID poLineId = po.getLines().get(0).getId();

        // Chiếm trước 6/10 -> chỉ còn lại 4
        capacityAllocationService.reserve(poLineId, new BigDecimal("6.0000"), new BigDecimal("600000.0000"), false);

        InvoiceResponse inv = createInvoice(supplier.getId(), List.of(
                new InvoiceLineRequest(1, null, "ITEM-MAN-CAP", "Vượt hạn mức",
                        new BigDecimal("6"), new BigDecimal("100000"), new BigDecimal("0.10"))
        ));
        UUID invLineId = invoiceRepository.findWithLinesById(inv.id()).orElseThrow().getLines().get(0).getId();

        String payload = """
                {
                  "invoice_id": "%s",
                  "require_grn": false,
                  "allocations": [
                    {
                      "invoice_line_id": "%s",
                      "po_line_id": "%s",
                      "qty": "6.0000"
                    }
                  ]
                }
                """.formatted(inv.id(), invLineId, poLineId);

        MvcResult result = mockMvc.perform(post("/api/matches")
                        .with(authentication(matcherAuth()))
                        .with(csrf())
                        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("ALLOCATION_CAPACITY_EXCEEDED"))
                .andExpect(jsonPath("$.capacity.poLineId").value(poLineId.toString()))
                .andReturn();

        JsonNode problem = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(new BigDecimal(problem.get("capacity").get("remainingQty").asText()))
                .isEqualByComparingTo("4.0000");

        // DB không đổi
        assertThat(capacityAllocationService.getSnapshot(poLineId).reservedQty())
                .isEqualByComparingTo("6.0000");
        Invoice reloaded = invoiceRepository.findWithLinesById(inv.id()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(InvoiceStatus.RECEIVED);
        assertThat(reloaded.getLines().get(0).getMatchedQty()).isEqualByComparingTo("0.0000");
        assertThat(matchProposalRepository.findByInvoiceIdOrderByCreatedAtDesc(inv.id())).isEmpty();
    }

    @Test
    @DisplayName("3 & 4. Hủy match -> hoàn hạn mức RELEASED, trả hóa đơn về RECEIVED, hủy lặp lại bị chặn (428 / 412 / 409)")
    void cancelManualMatch_releasesCapacityResetsInvoiceAndBlocksRepeatedCancel() throws Exception {
        Supplier supplier = createSupplierWithPolicy(false, "2.0000", "1.0000", "1000.0000");
        PurchaseOrder po = createPo(supplier.getId(), "ITEM-MAN-CXL", "10.0000", "100000.0000");
        UUID poLineId = po.getLines().get(0).getId();

        InvoiceResponse inv = createInvoice(supplier.getId(), List.of(
                new InvoiceLineRequest(1, null, "ITEM-MAN-CXL", "Hủy hoàn hạn mức",
                        new BigDecimal("10"), new BigDecimal("100000"), new BigDecimal("0.10"))
        ));
        UUID invLineId = invoiceRepository.findWithLinesById(inv.id()).orElseThrow().getLines().get(0).getId();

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
                """.formatted(inv.id(), invLineId, poLineId);

        MvcResult createResult = mockMvc.perform(post("/api/matches")
                        .with(authentication(matcherAuth()))
                        .with(csrf())
                        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isCreated())
                .andReturn();

        String createdEtag = createResult.getResponse().getHeader(HttpHeaders.ETAG);
        UUID matchId = UUID.fromString(
                objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asText()
        );

        // Thiếu If-Match -> 428
        mockMvc.perform(post("/api/matches/{matchId}/cancel", matchId)
                        .with(authentication(matcherAuth()))
                        .with(csrf())
                        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"Thiếu header\"}"))
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.code").value("PRECONDITION_REQUIRED"));

        // Hủy hợp lệ
        MvcResult cancelResult = mockMvc.perform(post("/api/matches/{matchId}/cancel", matchId)
                        .with(authentication(matcherAuth()))
                        .with(csrf())
                        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
                        .header(HttpHeaders.IF_MATCH, createdEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"Hủy để đối chiếu lại\"}"))
                .andExpect(status().isOk())
                .andExpect(header().exists(HttpHeaders.ETAG))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.allocationState").value("RELEASED"))
                .andReturn();

        String cancelledEtag = cancelResult.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(cancelledEtag).isNotEqualTo(createdEtag);

        // Xác nhận hoàn hạn mức về 0 và hóa đơn quay về RECEIVED (kèm matched_qty == 0)
        assertThat(capacityAllocationService.getSnapshot(poLineId).reservedQty())
                .isEqualByComparingTo("0.0000");
        assertThat(capacityAllocationService.getSnapshot(poLineId).reservedAmount())
                .isEqualByComparingTo("0.0000");

        Match cancelledMatch = matchProposalRepository.findWithLinesById(matchId).orElseThrow();
        assertThat(cancelledMatch.getStatus()).isEqualTo(MatchStatus.CANCELLED);
        assertThat(cancelledMatch.getAllocationState()).isEqualTo(AllocationState.RELEASED);

        Invoice reloaded = invoiceRepository.findWithLinesById(inv.id()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(InvoiceStatus.RECEIVED);
        assertThat(reloaded.getLines().get(0).getMatchedQty()).isEqualByComparingTo("0.0000");

        // Hủy lặp lại với ETag cũ -> 412 VERSION_CONFLICT
        mockMvc.perform(post("/api/matches/{matchId}/cancel", matchId)
                        .with(authentication(matcherAuth()))
                        .with(csrf())
                        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
                        .header(HttpHeaders.IF_MATCH, createdEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"Hủy lặp ETag cũ\"}"))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        // Hủy lặp lại với ETag mới nhất -> 409 INVALID_STATE_TRANSITION
        mockMvc.perform(post("/api/matches/{matchId}/cancel", matchId)
                        .with(authentication(matcherAuth()))
                        .with(csrf())
                        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
                        .header(HttpHeaders.IF_MATCH, cancelledEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"Hủy lặp ETag mới\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));

        // Hạn mức vẫn giữ nguyên 0 (không trừ âm)
        assertThat(capacityAllocationService.getSnapshot(poLineId).reservedQty())
                .isEqualByComparingTo("0.0000");
    }

    @Test
    @DisplayName("Bonus: Match có sai lệch -> ApprovalPreconditionChecker chặn duyệt; hủy match -> đóng ngoại lệ OPEN")
    void manualMatchWithVariance_blocksApprovalAndDismissesExceptionsOnCancel() throws Exception {
        Supplier supplier = createSupplierWithPolicy(true, "2.0000", "1.0000", "1000.0000");
        PurchaseOrder po = createPo(supplier.getId(), "ITEM-MAN-VAR", "10.0000", "100000.0000");
        UUID poLineId = po.getLines().get(0).getId();
        receiveGrn(po, poLineId, "10.0000");

        // Lệch giá +10% (110.000 > 100.000) và không truyền grn_line_id -> tạo ngoại lệ OPEN
        InvoiceResponse inv = createInvoice(supplier.getId(), List.of(
                new InvoiceLineRequest(1, null, "ITEM-MAN-VAR", "Sai lệch giá",
                        new BigDecimal("10"), new BigDecimal("110000"), new BigDecimal("0.10"))
        ));
        UUID invLineId = invoiceRepository.findWithLinesById(inv.id()).orElseThrow().getLines().get(0).getId();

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
                """.formatted(inv.id(), invLineId, poLineId);

        MvcResult createResult = mockMvc.perform(post("/api/matches")
                        .with(authentication(matcherAuth()))
                        .with(csrf())
                        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isCreated())
                .andReturn();

        String createdEtag = createResult.getResponse().getHeader(HttpHeaders.ETAG);
        UUID matchId = UUID.fromString(
                objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asText()
        );

        assertThat(matchExceptionRepository.findAllByInvoiceIdAndStatus(inv.id(), ExceptionStatus.OPEN))
                .isNotEmpty();

        assertThatThrownBy(() -> approvalPreconditionChecker.assertCanApprove(matchId))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));

        // Hủy match -> ngoại lệ OPEN phải được dismiss (không chặn ghép lại về sau)
        mockMvc.perform(post("/api/matches/{matchId}/cancel", matchId)
                        .with(authentication(matcherAuth()))
                        .with(csrf())
                        .header(IDEMPOTENCY_KEY, UUID.randomUUID().toString())
                        .header(HttpHeaders.IF_MATCH, createdEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"Hủy để điều chỉnh giá\"}"))
                .andExpect(status().isOk());

        assertThat(matchExceptionRepository.findAllByMatchIdAndStatus(matchId, ExceptionStatus.OPEN))
        .isEmpty();

        // MISSING_PO cấp hóa đơn (matchId = null) đã được đóng (WAIVED) ngay khi ghép đủ dòng vào PO,
        // không phải bị hủy (DISMISSED) nhầm theo Match
        assertThat(matchExceptionRepository.findAllByInvoiceIdAndStatus(inv.id(), ExceptionStatus.OPEN)).isEmpty();
        assertThat(matchExceptionRepository.findAllByInvoiceIdAndStatus(inv.id(), ExceptionStatus.WAIVED))
                .extracting(ex -> ex.getExceptionType() + " (matchId=" + ex.getMatchId() + ")")
                .containsExactly(ExceptionType.MISSING_PO + " (matchId=null)");
    }

    // ==================== Helpers ====================

    private static Authentication matcherAuth() {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), "matcher_be6", Set.of(Role.MATCHER));
        return new UsernamePasswordAuthenticationToken(
                user, null, List.of(new SimpleGrantedAuthority("ROLE_MATCHER"))
        );
    }

    private Supplier createSupplierWithPolicy(boolean requireGrn, String qtyTol, String priceTol, String amtTol) {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        String tax = "04" + String.format("%08d", Math.abs(UUID.randomUUID().hashCode()) % 100_000_000);
        Supplier supplier = supplierRepository.save(new Supplier("SUP-M6-" + tag, "NCC " + tag, tax, "TP. HCM"));
        tolerancePolicyService.create(new TolerancePolicyRequest(
                "Policy-M6-" + tag,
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
        String poNo = "PO-M6-" + UUID.randomUUID().toString().substring(0, 6);
        PurchaseOrder po = new PurchaseOrder(poNo, supplierId, LocalDate.of(2026, 11, 1),
                com.tmw.backend.purchaseorder.CurrencyCode.VND);
        po.addLine(new PurchaseOrderLine(1, itemCode, "Hàng " + itemCode,
                new BigDecimal(qty), new BigDecimal(unitPrice), new BigDecimal("0.1000")));
        return purchaseOrderService.createOrder(po);
    }

    private void receiveGrn(PurchaseOrder po, UUID poLineId, String qty) {
        String grnNo = "GRN-M6-" + UUID.randomUUID().toString().substring(0, 6);
        goodsReceiptService.create(new CreateGoodsReceiptRequest(
                grnNo, po.getId(), LocalDate.of(2026, 11, 3), "Nhập kho test BE-6",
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
                supplierId, null, "1C26TM6",
                "INV-" + UUID.randomUUID().toString().substring(0, 8),
                LocalDate.of(2026, 11, 15),
                CurrencyCode.VND,
                subtotal, vat, total, lines
        ));
    }
}