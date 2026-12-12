package com.tmw.backend.matching.run;

import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.allocation.api.CapacitySnapshot;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.goodsreceipt.dto.CreateGoodsReceiptRequest;
import com.tmw.backend.goodsreceipt.dto.GoodsReceiptLineRequest;
import com.tmw.backend.goodsreceipt.dto.GoodsReceiptResponse;
import com.tmw.backend.goodsreceipt.service.GoodsReceiptService;
import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.invoice.api.InvoiceLifecycleApi;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.masterdata.dto.TolerancePolicyRequest;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.masterdata.service.TolerancePolicyService;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.matching.api.MatchSource;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.matching.repository.MatchProposalRepository;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Kiểm thử tích hợp POST /invoices/{id}/match-runs (gọi thẳng MatchRunService) trên PostgreSQL thật.
 * Mỗi test dùng NCC riêng nên ứng viên của test này không lẫn sang test khác.
 */
@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
class MatchRunIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void registerPgProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    private static final BigDecimal PRICE = new BigDecimal("100000.0000");
    private static final BigDecimal VAT = new BigDecimal("0.1000");

    @Autowired private MatchRunService matchRunService;
    @Autowired private SupplierRepository supplierRepository;
    @Autowired private TolerancePolicyService tolerancePolicyService;
    @Autowired private PurchaseOrderService purchaseOrderService;
    @Autowired private GoodsReceiptService goodsReceiptService;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private InvoiceLifecycleApi invoiceLifecycleApi;
    @Autowired private MatchProposalRepository matchRepository;
    @Autowired private CapacityAllocationService capacityAllocationService;
    @Autowired private PlatformTransactionManager transactionManager;

    private final UUID actorId = UUID.randomUUID();

    @BeforeEach
    void authenticate() {
        AuthenticatedUser user = new AuthenticatedUser(actorId, "matcher-test", Set.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ 6 kịch bản

    @Test
    @DisplayName("Khớp hoàn hảo 3 chiều → MATCHED, một dòng có GRN, không ngoại lệ, giữ chỗ đúng 10")
    void perfectThreeWayMatch() {
        Supplier supplier = newSupplier("PERFECT", true);
        PurchaseOrder po = newPo(supplier, "10");
        PurchaseOrderLine poLine = po.getLines().get(0);
        UUID grnLineId = receive(po, poLine, "10", LocalDate.of(2026, 11, 2));
        Invoice invoice = newInvoice(supplier, po.getId(), PRICE, "10");

        MatchRunResult result = matchRunService.run(invoice.getId(), actorId);

        assertThat(result.invoiceStatus()).isEqualTo(InvoiceStatus.MATCHED);
        assertThat(result.exceptions()).isEmpty();
        assertThat(result.grnRequired()).isTrue();
        MatchProposal match = result.match();
        assertThat(match).isNotNull();
        assertThat(match.source()).isEqualTo(MatchSource.AUTO);
        assertThat(match.status()).isEqualTo(MatchStatus.PROPOSED);
        assertThat(match.hasVarianceException()).isFalse();
        assertThat(match.lines()).hasSize(1);
        assertThat(match.lines().get(0).grnLineId()).isEqualTo(grnLineId);
        assertThat(match.lines().get(0).matchedQty()).isEqualByComparingTo("10");
        assertThat(match.lines().get(0).withinTolerance()).isTrue();

        assertThat(capacity(poLine).reservedQty()).isEqualByComparingTo("10");
        assertThat(invoiceLine(invoice.getId()).getMatchedQty()).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("Lệch giá ngoài dung sai → vẫn tạo Match nhưng dòng ngoài dung sai + PRICE_VARIANCE, hóa đơn EXCEPTION")
    void priceVarianceOutsideTolerance() {
        Supplier supplier = newSupplier("PRICE", true);
        // PO đặt 20 để hạn mức GIÁ TRỊ (20 × 100.000) đủ chứa 10 × 110.000; nếu PO chỉ 10 thì
        // giữ chỗ bị từ chối vì vượt giá trị PO (CAPACITY_EXCEEDED) – xem test capacityExceededByAmount.
        PurchaseOrder po = newPo(supplier, "20");
        receive(po, po.getLines().get(0), "10", LocalDate.of(2026, 11, 2));
        Invoice invoice = newInvoice(supplier, po.getId(), new BigDecimal("110000.0000"), "10");

        MatchRunResult result = matchRunService.run(invoice.getId(), actorId);

        assertThat(result.invoiceStatus()).isEqualTo(InvoiceStatus.EXCEPTION);
        assertThat(result.match()).isNotNull();
        assertThat(result.match().hasVarianceException()).isTrue();
        assertThat(result.match().lines().get(0).withinTolerance()).isFalse();
        assertThat(types(result)).contains(ExceptionType.PRICE_VARIANCE);
        assertThat(result.exceptions()).allMatch(e -> result.match().id().equals(e.matchId()));
    }

    @Test
    @DisplayName("Thiếu GRN (chính sách bắt buộc GRN) → không Match, MISSING_GRN, không giữ chỗ")
    void missingGrn() {
        Supplier supplier = newSupplier("NOGRN", true);
        PurchaseOrder po = newPo(supplier, "10");
        PurchaseOrderLine poLine = po.getLines().get(0);
        Invoice invoice = newInvoice(supplier, po.getId(), PRICE, "10");

        MatchRunResult result = matchRunService.run(invoice.getId(), actorId);

        assertThat(result.invoiceStatus()).isEqualTo(InvoiceStatus.EXCEPTION);
        assertThat(result.match()).isNull();
        assertThat(types(result)).containsExactly(ExceptionType.MISSING_GRN);
        assertThat(result.exceptions().get(0).poLineId()).isEqualTo(poLine.getId());
        assertThat(capacity(poLine).reservedQty()).isEqualByComparingTo("0");
        assertThat(invoiceLine(invoice.getId()).getMatchedQty()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("Vượt hạn mức PO → ghép phần còn hạn mức (10), phần dư 5 thành CAPACITY_EXCEEDED")
    void capacityExceeded() {
        Supplier supplier = newSupplier("CAP", true);
        PurchaseOrder po = newPo(supplier, "10");
        PurchaseOrderLine poLine = po.getLines().get(0);
        receive(po, poLine, "10", LocalDate.of(2026, 11, 2));
        Invoice invoice = newInvoice(supplier, po.getId(), PRICE, "15");

        MatchRunResult result = matchRunService.run(invoice.getId(), actorId);

        assertThat(result.invoiceStatus()).isEqualTo(InvoiceStatus.EXCEPTION);
        assertThat(result.match()).isNotNull();
        assertThat(result.match().lines()).hasSize(1);
        assertThat(result.match().lines().get(0).matchedQty()).isEqualByComparingTo("10");
        assertThat(types(result)).containsExactly(ExceptionType.CAPACITY_EXCEEDED);
        assertThat(result.exceptions().get(0).details().get("missing_qty").toString()).startsWith("5");
        assertThat(capacity(poLine).reservedQty()).isEqualByComparingTo("10");
        assertThat(capacity(poLine).remainingQty()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("Nhiều GRN từng phần → tách dòng 30 + 20 theo GRN cũ trước (FIFO)")
    void multiplePartialGrns() {
        Supplier supplier = newSupplier("FIFO", true);
        PurchaseOrder po = newPo(supplier, "50");
        PurchaseOrderLine poLine = po.getLines().get(0);
        UUID older = receive(po, poLine, "30", LocalDate.of(2026, 11, 2));
        UUID newer = receive(po, poLine, "20", LocalDate.of(2026, 11, 3));
        Invoice invoice = newInvoice(supplier, po.getId(), PRICE, "50");

        MatchRunResult result = matchRunService.run(invoice.getId(), actorId);

        assertThat(result.invoiceStatus()).isEqualTo(InvoiceStatus.MATCHED);
        assertThat(result.exceptions()).isEmpty();
        List<MatchProposal.MatchLineProposal> lines = result.match().lines();
        assertThat(lines).hasSize(2);
        assertThat(lines).extracting(MatchProposal.MatchLineProposal::grnLineId).containsExactly(older, newer);
        assertThat(lines.get(0).matchedQty()).isEqualByComparingTo("30");
        assertThat(lines.get(1).matchedQty()).isEqualByComparingTo("20");
        assertThat(capacity(poLine).reservedQty()).isEqualByComparingTo("50");
    }

    @Test
    @DisplayName("Một hóa đơn ghép nhiều PO → 30 từ PO-A + 40 từ PO-B")
    void oneInvoiceManyPurchaseOrders() {
        Supplier supplier = newSupplier("MULTI", true);
        PurchaseOrder poA = newPo(supplier, "30");
        PurchaseOrder poB = newPo(supplier, "40");
        receive(poA, poA.getLines().get(0), "30", LocalDate.of(2026, 11, 2));
        receive(poB, poB.getLines().get(0), "40", LocalDate.of(2026, 11, 2));
        Invoice invoice = newInvoice(supplier, null, PRICE, "70");

        MatchRunResult result = matchRunService.run(invoice.getId(), actorId);

        assertThat(result.invoiceStatus()).isEqualTo(InvoiceStatus.MATCHED);
        assertThat(result.exceptions()).isEmpty();
        assertThat(result.match().lines()).hasSize(2);
        assertThat(result.match().lines()).extracting(MatchProposal.MatchLineProposal::poId)
                .containsExactlyInAnyOrder(poA.getId(), poB.getId());
        assertThat(capacity(poA.getLines().get(0)).remainingQty()).isEqualByComparingTo("0");
        assertThat(capacity(poB.getLines().get(0)).remainingQty()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("Giá hóa đơn cao hơn PO làm vượt giá trị PO → không giữ chỗ, CAPACITY_EXCEEDED")
    void capacityExceededByAmount() {
        Supplier supplier = newSupplier("CAPAMT", true);
        PurchaseOrder po = newPo(supplier, "10");
        PurchaseOrderLine poLine = po.getLines().get(0);
        receive(po, poLine, "10", LocalDate.of(2026, 11, 2));
        Invoice invoice = newInvoice(supplier, po.getId(), new BigDecimal("110000.0000"), "10");

        MatchRunResult result = matchRunService.run(invoice.getId(), actorId);

        assertThat(result.invoiceStatus()).isEqualTo(InvoiceStatus.EXCEPTION);
        assertThat(result.match()).isNull();
        assertThat(types(result)).containsExactly(ExceptionType.CAPACITY_EXCEEDED);
        assertThat(capacity(poLine).reservedQty()).isEqualByComparingTo("0");
    }

    // ------------------------------------------------------------------ đồng thời / chạy lại

    @Test
    @DisplayName("Hóa đơn đang bị khóa bởi lượt chạy khác → 409 ngay (NOWAIT), không thay đổi dữ liệu")
    void concurrentRunIsRejectedWith409() throws Exception {
        Supplier supplier = newSupplier("LOCK", true);
        PurchaseOrder po = newPo(supplier, "10");
        PurchaseOrderLine poLine = po.getLines().get(0);
        receive(po, poLine, "10", LocalDate.of(2026, 11, 2));
        Invoice invoice = newInvoice(supplier, po.getId(), PRICE, "10");

        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> holder = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
                invoiceLifecycleApi.lockForMatching(invoice.getId());
                locked.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> matchRunService.run(invoice.getId(), actorId))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                            .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));

            release.countDown();
            holder.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }

        assertThat(invoiceRepository.findById(invoice.getId()).orElseThrow().getStatus()).isEqualTo(InvoiceStatus.RECEIVED);
        assertThat(capacity(poLine).reservedQty()).isEqualByComparingTo("0");

        // Khóa đã nhả → chạy được bình thường
        assertThat(matchRunService.run(invoice.getId(), actorId).invoiceStatus()).isEqualTo(InvoiceStatus.MATCHED);
    }

    @Test
    @DisplayName("Chạy lại khi đã có Match PROPOSED → 409, không giữ chỗ thêm")
    void rerunWithActiveMatchIsRejected() {
        Supplier supplier = newSupplier("RERUN", true);
        PurchaseOrder po = newPo(supplier, "10");
        PurchaseOrderLine poLine = po.getLines().get(0);
        receive(po, poLine, "10", LocalDate.of(2026, 11, 2));
        Invoice invoice = newInvoice(supplier, po.getId(), PRICE, "10");
        matchRunService.run(invoice.getId(), actorId);

        assertThatThrownBy(() -> matchRunService.run(invoice.getId(), actorId))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        assertThat(capacity(poLine).reservedQty()).isEqualByComparingTo("10");
        assertThat(matchRepository.existsByInvoiceIdAndStatusIn(invoice.getId(), Set.of(MatchStatus.PROPOSED))).isTrue();
    }

    @Test
    @DisplayName("Chính sách KHÔNG bắt buộc GRN → khớp 2 chiều dù chưa nhập kho")
    void twoWayWhenPolicyDoesNotRequireGrn() {
        Supplier supplier = newSupplier("TWOWAY", false);
        PurchaseOrder po = newPo(supplier, "10");
        Invoice invoice = newInvoice(supplier, po.getId(), PRICE, "10");

        MatchRunResult result = matchRunService.run(invoice.getId(), actorId);

        assertThat(result.grnRequired()).isFalse();
        assertThat(result.invoiceStatus()).isEqualTo(InvoiceStatus.MATCHED);
        assertThat(result.match().lines().get(0).grnLineId()).isNull();
    }

    // ------------------------------------------------------------------ fixtures

    private Supplier newSupplier(String tag, boolean requireGrn) {
        String suffix = tag + "-" + UUID.randomUUID().toString().substring(0, 6);
        Supplier supplier = supplierRepository.save(new Supplier(
                "SUP-" + suffix,
                "NCC " + suffix,
                "020" + String.format("%07d", Math.floorMod(suffix.hashCode(), 10_000_000)),
                "Hà Nội"
        ));
        tolerancePolicyService.create(new TolerancePolicyRequest(
                "Dung sai " + suffix,
                supplier.getId(),
                null,
                null,
                null,
                "2",
                "2",
                "50000",
                requireGrn,
                false,
                true
        ));
        return supplier;
    }

    private PurchaseOrder newPo(Supplier supplier, String qty) {
        PurchaseOrder po = new PurchaseOrder(
                "PO-" + UUID.randomUUID().toString().substring(0, 8),
                supplier.getId(),
                LocalDate.of(2026, 11, 1),
                com.tmw.backend.purchaseorder.CurrencyCode.VND
        );
        po.addLine(new PurchaseOrderLine(1, "ITEM-01", "Hàng hóa mẫu", new BigDecimal(qty), PRICE, VAT));
        return purchaseOrderService.createOrder(po);
    }

    /** Tạo GRN một dòng, trả về grnLineId. */
    private UUID receive(PurchaseOrder po, PurchaseOrderLine poLine, String qty, LocalDate receivedDate) {
        GoodsReceiptResponse grn = goodsReceiptService.create(new CreateGoodsReceiptRequest(
                "GRN-" + UUID.randomUUID().toString().substring(0, 8),
                po.getId(),
                receivedDate,
                null,
                List.of(new GoodsReceiptLineRequest(poLine.getId(), new BigDecimal(qty), null))
        ));
        return grn.lines().get(0).id();
    }

    private Invoice newInvoice(Supplier supplier, UUID poId, BigDecimal unitPrice, String qty) {
        Invoice invoice = new Invoice(
                supplier.getId(),
                poId,
                "1C26TAA",
                "INV-" + UUID.randomUUID().toString().substring(0, 8),
                LocalDate.of(2026, 11, 5),
                CurrencyCode.VND,
                UUID.randomUUID()
        );
        invoice.addLine(new InvoiceLine(1, null, "ITEM-01", "Hàng hóa mẫu", new BigDecimal(qty), unitPrice, VAT));
        return invoiceRepository.saveAndFlush(invoice);
    }

    private CapacitySnapshot capacity(PurchaseOrderLine poLine) {
        return capacityAllocationService.getSnapshot(poLine.getId());
    }

    private InvoiceLine invoiceLine(UUID invoiceId) {
        return invoiceRepository.findWithLinesById(invoiceId).orElseThrow().getLines().get(0);
    }

    private static List<ExceptionType> types(MatchRunResult result) {
        return result.exceptions().stream().map(MatchExceptionDto::exceptionType).toList();
    }
}
