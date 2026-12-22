package com.tmw.backend.invoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.tmw.backend.allocation.api.AllocationCapacityExceededException;
import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.allocation.api.CapacitySnapshot;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceLifecycleApi;
import com.tmw.backend.invoice.api.InvoiceLifecycleSnapshot;
import com.tmw.backend.invoice.api.InvoiceLineAllocationRequest;
import com.tmw.backend.invoice.api.InvoiceLineSnapshot;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;
import com.tmw.backend.testinfra.PostgresContainerBase;

@SpringBootTest
class InvoicePhase3LockAndCoordinationIntegrationTest extends PostgresContainerBase {

    @Autowired
    private InvoiceLifecycleApi invoiceLifecycleApi;

    @Autowired
    private InvoiceRepository invoiceRepository;

    @Autowired
    private SupplierRepository supplierRepository;

    @Autowired
    private PurchaseOrderService purchaseOrderService;

    @Autowired
    private CapacityAllocationService capacityAllocationService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("FOR UPDATE NOWAIT: hai luồng chạy đối chiếu đồng thời trên cùng hóa đơn -> luồng 1 thành công, luồng 2 nhận 409 LOCK_CONFLICT")
    void concurrentStartMatching_secondThreadReceives409Conflict() throws Exception {
        Supplier supplier = createSupplier();
        Invoice invoice = createInvoice(supplier.getId(), null, new BigDecimal("20.0000"));
        UUID invoiceId = invoice.getId();

        TransactionTemplate requiresNewTx = new TransactionTemplate(transactionManager);
        requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        CountDownLatch thread1LockedInvoice = new CountDownLatch(1);
        CountDownLatch thread2AttemptedLock = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<InvoiceStatus> thread1Future = pool.submit(() ->
                    requiresNewTx.execute(status -> {
                        InvoiceLifecycleSnapshot started = invoiceLifecycleApi.startMatching(invoiceId);
                        assertThat(started.status()).isEqualTo(InvoiceStatus.MATCHING);
                        thread1LockedInvoice.countDown();
                        try {
                            assertThat(thread2AttemptedLock.await(5, TimeUnit.SECONDS)).isTrue();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(e);
                        }
                        return invoiceLifecycleApi.completeMatching(invoiceId, false, null).status();
                    })
            );

            Future<ErrorCode> thread2Future = pool.submit(() -> {
                assertThat(thread1LockedInvoice.await(5, TimeUnit.SECONDS)).isTrue();
                try {
                    requiresNewTx.executeWithoutResult(status -> invoiceLifecycleApi.startMatching(invoiceId));
                    return null;
                } catch (BusinessException ex) {
                    return ex.getErrorCode();
                } finally {
                    thread2AttemptedLock.countDown();
                }
            });

            assertThat(thread1Future.get(10, TimeUnit.SECONDS)).isEqualTo(InvoiceStatus.MATCHED);
            ErrorCode thread2Error = thread2Future.get(10, TimeUnit.SECONDS);
            assertThat(thread2Error).isEqualTo(ErrorCode.LOCK_CONFLICT);
            assertThat(thread2Error.getStatus().value()).isEqualTo(409);

            Invoice persisted = invoiceRepository.findById(invoiceId).orElseThrow();
            assertThat(persisted.getStatus()).isEqualTo(InvoiceStatus.MATCHED);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("Phối hợp BE-3 & BE-4: đặt chỗ và giải phóng matched_qty + PO capacity trong cùng transaction")
    void coordinatedReserveAndRelease_updatesBothInvoiceAndPoCapacityAtomically() {
        Supplier supplier = createSupplier();
        PurchaseOrder po = createPo(supplier.getId(), new BigDecimal("100.0000"), new BigDecimal("10000.0000"));
        UUID poLineId = po.getLines().get(0).getId();

        Invoice invoice = createInvoice(supplier.getId(), poLineId, new BigDecimal("40.0000"));
        UUID invoiceId = invoice.getId();
        UUID invoiceLineId = invoice.getLines().get(0).getId();

        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        tx.executeWithoutResult(status -> {
            invoiceLifecycleApi.startMatching(invoiceId);
            capacityAllocationService.reserve(poLineId, new BigDecimal("40.0000"), new BigDecimal("440000.0000"));
            invoiceLifecycleApi.reserveMatchedQuantities(
                    invoiceId,
                    List.of(new InvoiceLineAllocationRequest(invoiceLineId, new BigDecimal("40.0000")))
            );
            invoiceLifecycleApi.completeMatching(invoiceId, false, null);
        });

        Invoice afterMatch = invoiceRepository.findWithLinesById(invoiceId).orElseThrow();
        assertThat(afterMatch.getStatus()).isEqualTo(InvoiceStatus.MATCHED);
        assertThat(afterMatch.getLines().get(0).getMatchedQty()).isEqualByComparingTo("40.0000");

        CapacitySnapshot poCapAfterMatch = capacityAllocationService.getSnapshot(poLineId);
        assertThat(poCapAfterMatch.reservedQty()).isEqualByComparingTo("40.0000");

        tx.executeWithoutResult(status -> {
            invoiceLifecycleApi.releaseMatchedQuantities(
                    invoiceId,
                    List.of(new InvoiceLineAllocationRequest(invoiceLineId, new BigDecimal("40.0000")))
            );
            capacityAllocationService.release(poLineId, new BigDecimal("40.0000"), new BigDecimal("440000.0000"));
            invoiceLifecycleApi.resetToReceived(invoiceId);
        });

        List<InvoiceLineSnapshot> lineSnapshots = invoiceLifecycleApi.getLineSnapshots(invoiceId);
        assertThat(lineSnapshots.get(0).matchedQty()).isEqualByComparingTo("0.0000");
        assertThat(invoiceRepository.findById(invoiceId).orElseThrow().getStatus()).isEqualTo(InvoiceStatus.RECEIVED);
        assertThat(capacityAllocationService.getSnapshot(poLineId).reservedQty()).isEqualByComparingTo("0.0000");
    }

    @Test
    @DisplayName("startMatching & completeMatching: chuyển RECEIVED -> MATCHING -> EXCEPTION kèm lý do")
    void startAndCompleteMatchingWithExceptions_transitionsToException() {
        Supplier supplier = createSupplier();
        Invoice invoice = createInvoice(supplier.getId(), null, new BigDecimal("15.0000"));
        UUID invoiceId = invoice.getId();

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            InvoiceLifecycleSnapshot started = invoiceLifecycleApi.startMatching(invoiceId);
            assertThat(started.status()).isEqualTo(InvoiceStatus.MATCHING);
            InvoiceLifecycleSnapshot completed = invoiceLifecycleApi.completeMatching(
                    invoiceId,
                    true,
                    "Lệch đơn giá vượt ngưỡng cho phép"
            );
            assertThat(completed.status()).isEqualTo(InvoiceStatus.EXCEPTION);
        });

        Invoice persisted = invoiceRepository.findById(invoiceId).orElseThrow();
        assertThat(persisted.getStatus()).isEqualTo(InvoiceStatus.EXCEPTION);
        assertThat(persisted.getStatusReason()).isEqualTo("Lệch đơn giá vượt ngưỡng cho phép");
    }

    @Test
    @DisplayName("Lỗi giữa chừng khi đối chiếu: rollback toàn bộ, hóa đơn không bị kẹt ở MATCHING và BE-3 không bị giữ chỗ treo")
    void midProcessFailure_rollsBackCleanlyWithoutStuckMatchingState() {
        Supplier supplier = createSupplier();
        PurchaseOrder po = createPo(supplier.getId(), new BigDecimal("100.0000"), new BigDecimal("10000.0000"));
        UUID poLineId = po.getLines().get(0).getId();

        Invoice invoice = createInvoice(supplier.getId(), poLineId, new BigDecimal("30.0000"));
        UUID invoiceId = invoice.getId();
        UUID invoiceLineId = invoice.getLines().get(0).getId();

        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            invoiceLifecycleApi.startMatching(invoiceId);
            capacityAllocationService.reserve(poLineId, new BigDecimal("30.0000"), new BigDecimal("330000.0000"));
            invoiceLifecycleApi.reserveMatchedQuantities(
                    invoiceId,
                    List.of(new InvoiceLineAllocationRequest(invoiceLineId, new BigDecimal("50.0000")))
            );
        })).isInstanceOf(BusinessException.class);

        Invoice afterFailureA = invoiceRepository.findWithLinesById(invoiceId).orElseThrow();
        assertThat(afterFailureA.getStatus()).isEqualTo(InvoiceStatus.RECEIVED);
        assertThat(afterFailureA.getLines().get(0).getMatchedQty()).isEqualByComparingTo("0.0000");
        assertThat(capacityAllocationService.getSnapshot(poLineId).reservedQty()).isEqualByComparingTo("0.0000");

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            invoiceLifecycleApi.startMatching(invoiceId);
            capacityAllocationService.reserve(poLineId, new BigDecimal("150.0000"), new BigDecimal("1650000.0000"));
        })).isInstanceOf(AllocationCapacityExceededException.class);

        Invoice afterFailureB = invoiceRepository.findById(invoiceId).orElseThrow();
        assertThat(afterFailureB.getStatus()).isEqualTo(InvoiceStatus.RECEIVED);
    }

    @Test
    @DisplayName("REQUIRES_NEW: startMatching đã commit nhưng bước sau lỗi -> abortMatching đưa về RECEIVED, không kẹt MATCHING")
    void requiresNewStartMatching_whenDownstreamFails_abortMatchingPreventsStuckState() {
        Supplier supplier = createSupplier();
        PurchaseOrder po = createPo(supplier.getId(), new BigDecimal("100.0000"), new BigDecimal("10000.0000"));
        UUID poLineId = po.getLines().get(0).getId();
        Invoice invoice = createInvoice(supplier.getId(), poLineId, new BigDecimal("25.0000"));
        UUID invoiceId = invoice.getId();

        TransactionTemplate requiresNewTx = new TransactionTemplate(transactionManager);
        requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        requiresNewTx.executeWithoutResult(status -> invoiceLifecycleApi.startMatching(invoiceId));
        assertThat(invoiceRepository.findById(invoiceId).orElseThrow().getStatus()).isEqualTo(InvoiceStatus.MATCHING);

        try {
            requiresNewTx.executeWithoutResult(status -> {
                throw new IllegalStateException("Simulated BE-5 failure after startMatching committed");
            });
        } catch (IllegalStateException ex) {
            requiresNewTx.executeWithoutResult(status ->
                    invoiceLifecycleApi.abortMatching(invoiceId, "Khôi phục sau lỗi: " + ex.getMessage())
            );
        }

        Invoice recovered = invoiceRepository.findById(invoiceId).orElseThrow();
        assertThat(recovered.getStatus()).isEqualTo(InvoiceStatus.RECEIVED);
        assertThat(recovered.getStatusReason()).contains("Simulated BE-5 failure");

        assertThatThrownBy(() -> requiresNewTx.executeWithoutResult(status ->
                invoiceLifecycleApi.abortMatching(invoiceId, "Gọi sai trạng thái")
        ))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    @DisplayName("DB constraint: matched_qty <= qty bị chặn trực tiếp ở tầng PostgreSQL")
    void dbConstraint_rejectsMatchedQtyExceedingQty() {
        Supplier supplier = createSupplier();
        Invoice invoice = createInvoice(supplier.getId(), null, new BigDecimal("10.0000"));
        UUID invoiceLineId = invoice.getLines().get(0).getId();

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE invoice_line SET matched_qty = 10.0001 WHERE id = ?",
                invoiceLineId
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    private Supplier createSupplier() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String randomTax = "03" + String.format("%08d", Math.floorMod(UUID.randomUUID().hashCode(), 100_000_000));
        return supplierRepository.save(new Supplier("SUP-P3-" + suffix, "NCC Phase 3 " + suffix, randomTax, "TP. HCM"));
    }

    private PurchaseOrder createPo(UUID supplierId, BigDecimal qty, BigDecimal unitPrice) {
        String poNo = "PO-P3-" + UUID.randomUUID().toString().substring(0, 6);
        PurchaseOrder po = new PurchaseOrder(poNo, supplierId, LocalDate.of(2026, 11, 5), com.tmw.backend.purchaseorder.CurrencyCode.VND);
        po.addLine(new PurchaseOrderLine(1, "ITEM-01", "Vật tư test", qty, unitPrice, new BigDecimal("0.1000")));
        return purchaseOrderService.createOrder(po);
    }

    private Invoice createInvoice(UUID supplierId, UUID poLineId, BigDecimal qty) {
        String invNo = "INV-" + UUID.randomUUID().toString().substring(0, 8);
        Invoice invoice = new Invoice(
                supplierId,
                null,
                "1C26TAA",
                invNo,
                LocalDate.of(2026, 11, 15),
                CurrencyCode.VND,
                UUID.randomUUID()
        );
        invoice.addLine(new InvoiceLine(
                1,
                poLineId,
                "ITEM-01",
                "Vật tư test",
                qty,
                new BigDecimal("10000.0000"),
                new BigDecimal("0.1000")
        ));
        return invoiceRepository.saveAndFlush(invoice);
    }
}