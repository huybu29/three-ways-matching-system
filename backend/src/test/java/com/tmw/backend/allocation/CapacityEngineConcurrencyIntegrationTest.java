package com.tmw.backend.allocation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.tmw.backend.allocation.api.AllocationLineRequest;
import com.tmw.backend.allocation.api.BatchReservationResult;
import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.allocation.api.LineReservationResult;
import com.tmw.backend.allocation.api.PoLineCapacity;
import com.tmw.backend.allocation.api.ReconciliationReport;
import com.tmw.backend.allocation.api.ReleaseResult;
import com.tmw.backend.allocation.api.ReleaseStatus;
import com.tmw.backend.allocation.api.ReservationStatus;
import com.tmw.backend.allocation.repository.PoLineCapacityRepository;
import com.tmw.backend.allocation.service.CapacityAllocationServiceImpl;
import com.tmw.backend.allocation.service.CapacityReconciliationService;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.purchaseorder.CurrencyCode;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;
import com.tmw.backend.testinfra.ConcurrentTestRunner;
import com.tmw.backend.testinfra.PostgresContainerBase;
import com.tmw.backend.testinfra.TestFixtures;

import io.micrometer.core.instrument.MeterRegistry;

@SpringBootTest(properties = {
        "tmw.allocation.lock-timeout-ms=1000",
        "tmw.allocation.reconciliation.enabled=false"
})
class CapacityEngineConcurrencyIntegrationTest extends PostgresContainerBase {

    @Autowired private SupplierRepository supplierRepository;
    @Autowired private PurchaseOrderService purchaseOrderService;
    @Autowired private CapacityAllocationService allocationService;
    @Autowired private PoLineCapacityRepository capacityRepository;
    @Autowired private CapacityReconciliationService reconciliationService;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private MeterRegistry meterRegistry;

    private record PoFixture(UUID poId, UUID supplierId, List<UUID> lineIds) {
    }

    @Test
    @DisplayName("50 luồng cùng 1 dòng qua reserveBatch: trả cấu trúc 10 RESERVED, 40 CAPACITY_EXCEEDED kèm currentCapacity, không lỗi DB")
    void fiftyThreadsSameLine_viaReserveBatch_returnsStructuredResultsAndMaintainsInvariants() throws Exception {
        PoFixture po = createPoFixture(new BigDecimal("100.0000"), new BigDecimal("10000.0000"));
        UUID poLineId = po.lineIds().get(0);
        AllocationLineRequest req = new AllocationLineRequest(
                poLineId, new BigDecimal("10.0000"), new BigDecimal("100000.0000")
        );

        AtomicInteger reservedCount = new AtomicInteger(0);
        AtomicInteger exceededCount = new AtomicInteger(0);

        var result = ConcurrentTestRunner.runSameTask(50, () -> {
            BatchReservationResult res = allocationService.reserveBatch(List.of(req));
            LineReservationResult line = res.results().get(0);
            if (line.status() == ReservationStatus.RESERVED) {
                reservedCount.incrementAndGet();
            } else if (line.status() == ReservationStatus.CAPACITY_EXCEEDED && line.currentCapacity() != null) {
                exceededCount.incrementAndGet();
            }
            return res;
        });

        assertThat(result.failureCount()).isZero();
        assertThat(result.successCount()).isEqualTo(50);
        assertThat(reservedCount.get()).isEqualTo(10);
        assertThat(exceededCount.get()).isEqualTo(40);

        assertCapacityInvariants(
                poLineId,
                new BigDecimal("100.0000"),
                new BigDecimal("1000000.0000"),
                BigDecimal.ZERO,
                BigDecimal.ZERO
        );
    }

    @Test
    @DisplayName("40 luồng đảo thứ tự [lineA, lineB] và [lineB, lineA] qua reserveBatch: 0 deadlock, 0 timeout")
    void reversedOrderReserveBatch_noDeadlock() throws Exception {
        PoFixture po = createPoFixture(
                new BigDecimal("500.0000"), new BigDecimal("1000.0000"),
                new BigDecimal("500.0000"), new BigDecimal("1000.0000")
        );
        UUID lineA = po.lineIds().get(0);
        UUID lineB = po.lineIds().get(1);
        AtomicInteger allSucceededCount = new AtomicInteger(0);

        List<Callable<BatchReservationResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            List<AllocationLineRequest> batch = (i % 2 == 0)
                    ? List.of(
                            new AllocationLineRequest(lineA, new BigDecimal("10"), new BigDecimal("10000")),
                            new AllocationLineRequest(lineB, new BigDecimal("10"), new BigDecimal("10000")))
                    : List.of(
                            new AllocationLineRequest(lineB, new BigDecimal("10"), new BigDecimal("10000")),
                            new AllocationLineRequest(lineA, new BigDecimal("10"), new BigDecimal("10000")));
            tasks.add(() -> {
                BatchReservationResult res = allocationService.reserveBatch(batch);
                if (res.allSucceeded()) {
                    allSucceededCount.incrementAndGet();
                }
                return res;
            });
        }

        var result = ConcurrentTestRunner.runTasks(tasks);

        assertThat(result.failureCount()).isZero();
        assertThat(result.successCount()).isEqualTo(40);
        assertThat(allSucceededCount.get()).isEqualTo(40);

        assertCapacityInvariants(
                lineA,
                new BigDecimal("400.0000"),
                new BigDecimal("400000.0000"),
                BigDecimal.ZERO,
                BigDecimal.ZERO
        );
        assertCapacityInvariants(
                lineB,
                new BigDecimal("400.0000"),
                new BigDecimal("400000.0000"),
                BigDecimal.ZERO,
                BigDecimal.ZERO
        );
    }

    @Test
    @DisplayName("reserveBatch xử lý từng dòng: vượt hạn mức và trùng poLineId trong cùng batch không làm hỏng transaction")
    void reserveBatch_partialFailureAndDuplicateLine_preservesOriginalOrderWithoutRollback() {
        PoFixture po = createPoFixture(
                new BigDecimal("100.0000"), new BigDecimal("1000.0000"),
                new BigDecimal("20.0000"), new BigDecimal("1000.0000")
        );
        UUID lineA = po.lineIds().get(0);
        UUID lineB = po.lineIds().get(1);
        UUID missingId = UUID.randomUUID();

        BatchReservationResult batchResult = allocationService.reserveBatch(List.of(
                new AllocationLineRequest(lineA, new BigDecimal("60"), new BigDecimal("60000")),
                new AllocationLineRequest(lineB, new BigDecimal("50"), new BigDecimal("50000")),
                new AllocationLineRequest(missingId, new BigDecimal("5"), new BigDecimal("5000")),
                new AllocationLineRequest(lineA, new BigDecimal("60"), new BigDecimal("60000"))
        ));

        List<LineReservationResult> r = batchResult.results();
        assertThat(r).hasSize(4);

        assertThat(r.get(0).poLineId()).isEqualTo(lineA);
        assertThat(r.get(0).status()).isEqualTo(ReservationStatus.RESERVED);
        assertThat(r.get(0).currentCapacity().remainingQty()).isEqualByComparingTo("40.0000");

        assertThat(r.get(1).poLineId()).isEqualTo(lineB);
        assertThat(r.get(1).status()).isEqualTo(ReservationStatus.CAPACITY_EXCEEDED);
        assertThat(r.get(1).currentCapacity().remainingQty()).isEqualByComparingTo("20.0000");

        assertThat(r.get(2).poLineId()).isEqualTo(missingId);
        assertThat(r.get(2).status()).isEqualTo(ReservationStatus.NOT_FOUND);
        assertThat(r.get(2).currentCapacity()).isNull();

        assertThat(r.get(3).poLineId()).isEqualTo(lineA);
        assertThat(r.get(3).status()).isEqualTo(ReservationStatus.CAPACITY_EXCEEDED);
        assertThat(r.get(3).currentCapacity().remainingQty()).isEqualByComparingTo("40.0000");

        assertCapacityInvariants(
                lineA,
                new BigDecimal("60.0000"),
                new BigDecimal("60000.0000"),
                BigDecimal.ZERO,
                BigDecimal.ZERO
        );
        assertCapacityInvariants(
                lineB,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO
        );
    }

    @Test
    @DisplayName("releaseForMatchLine gọi lặp 20 luồng đồng thời + bỏ qua dòng ALLOCATED: chỉ giải phóng đúng 1 lần")
    void releaseForMatchLine_concurrentDuplicatesAndAllocatedLine_isIdempotent() throws Exception {
        PoFixture po = createPoFixture(new BigDecimal("100.0000"), new BigDecimal("1000.0000"));
        UUID poLineId = po.lineIds().get(0);

        allocationService.reserve(poLineId, new BigDecimal("30"), new BigDecimal("30000"));
        allocationService.reserve(poLineId, new BigDecimal("25"), new BigDecimal("25000"));
        allocationService.reserve(poLineId, new BigDecimal("20"), new BigDecimal("20000"));
        allocationService.confirm(poLineId, new BigDecimal("20"), new BigDecimal("20000"));

        UUID invoiceId = insertInvoiceFixture(po.supplierId(), po.poId());
        UUID matchId = insertMatchFixture(invoiceId);

        UUID invLine1 = insertInvoiceLineFixture(invoiceId, 1, poLineId, new BigDecimal("30"), new BigDecimal("1000"));
        UUID invLine2 = insertInvoiceLineFixture(invoiceId, 2, poLineId, new BigDecimal("25"), new BigDecimal("1000"));
        UUID invLine3 = insertInvoiceLineFixture(invoiceId, 3, poLineId, new BigDecimal("20"), new BigDecimal("1000"));

        UUID ml1 = insertMatchLineFixture(matchId, 1, invLine1, po.poId(), poLineId,
                new BigDecimal("30"), new BigDecimal("1000"), new BigDecimal("1000"), "RESERVED");
        insertMatchLineFixture(matchId, 2, invLine2, po.poId(), poLineId,
                new BigDecimal("25"), new BigDecimal("1000"), new BigDecimal("1000"), "RESERVED");
        UUID mlAllocated = insertMatchLineFixture(matchId, 3, invLine3, po.poId(), poLineId,
                new BigDecimal("20"), new BigDecimal("1000"), new BigDecimal("1000"), "ALLOCATED");

        AtomicInteger releasedCount = new AtomicInteger(0);
        AtomicInteger skippedCount = new AtomicInteger(0);

        var duplicateResults = ConcurrentTestRunner.runSameTask(20, () -> {
            ReleaseResult res = allocationService.releaseForMatchLine(ml1);
            if (res.released()) {
                releasedCount.incrementAndGet();
            } else if (res.status() == ReleaseStatus.SKIPPED_NOT_RESERVED) {
                skippedCount.incrementAndGet();
            }
            return res;
        });

        assertThat(duplicateResults.failureCount()).isZero();
        assertThat(releasedCount.get()).isEqualTo(1);
        assertThat(skippedCount.get()).isEqualTo(19);

        ReleaseResult allocatedSkip = allocationService.releaseForMatchLine(mlAllocated);
        assertThat(allocatedSkip.status()).isEqualTo(ReleaseStatus.SKIPPED_NOT_RESERVED);
        assertThat(allocatedSkip.previousAllocationState()).isEqualTo("ALLOCATED");

        assertCapacityInvariants(
                poLineId,
                new BigDecimal("25.0000"),
                new BigDecimal("25000.0000"),
                new BigDecimal("20.0000"),
                new BigDecimal("20000.0000")
        );

        ReconciliationReport report = reconciliationService.reconcileNow();
        assertThat(report.drifts()).noneMatch(d -> d.poLineId().equals(poLineId));
    }

    @Test
    @DisplayName("reserve và release xen kẽ 40 luồng trên cùng 1 dòng: giữ vững bất biến và đối soát 0 lệch")
    void interleavedReserveAndRelease_maintainsInvariantsAndReconcilesClean() throws Exception {
        PoFixture po = createPoFixture(new BigDecimal("200.0000"), new BigDecimal("1000.0000"));
        UUID poLineId = po.lineIds().get(0);
        UUID invoiceId = insertInvoiceFixture(po.supplierId(), po.poId());
        UUID matchId = insertMatchFixture(invoiceId);
        AtomicInteger lineNoSeq = new AtomicInteger(1);

        List<UUID> preReservedIds = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            int lineNo = lineNoSeq.getAndIncrement();
            allocationService.reserve(poLineId, new BigDecimal("10"), new BigDecimal("10000"));
            UUID invLineId = insertInvoiceLineFixture(invoiceId, lineNo, poLineId,
                    new BigDecimal("10"), new BigDecimal("1000"));
            preReservedIds.add(insertMatchLineFixture(matchId, lineNo, invLineId, po.poId(), poLineId,
                    new BigDecimal("10"), new BigDecimal("1000"), new BigDecimal("1000"), "RESERVED"));
        }

        AtomicInteger reserveWins = new AtomicInteger(0);
        AtomicInteger releaseWins = new AtomicInteger(0);
        List<Callable<Boolean>> mixedTasks = new ArrayList<>();

        for (int i = 0; i < 20; i++) {
            mixedTasks.add(() -> Boolean.TRUE.equals(transactionTemplate.execute(status -> {
                BatchReservationResult res = allocationService.reserveBatch(
                        List.of(new AllocationLineRequest(poLineId, new BigDecimal("10"), new BigDecimal("10000")))
                );
                if (res.allSucceeded()) {
                    int lineNo = lineNoSeq.getAndIncrement();
                    UUID invLineId = insertInvoiceLineFixture(invoiceId, lineNo, poLineId,
                            new BigDecimal("10"), new BigDecimal("1000"));
                    insertMatchLineFixture(matchId, lineNo, invLineId, po.poId(), poLineId,
                            new BigDecimal("10"), new BigDecimal("1000"), new BigDecimal("1000"), "RESERVED");
                    reserveWins.incrementAndGet();
                }
                return true;
            })));
        }
        for (UUID mlId : preReservedIds) {
            mixedTasks.add(() -> {
                ReleaseResult res = allocationService.releaseForMatchLine(mlId);
                if (res.released()) {
                    releaseWins.incrementAndGet();
                }
                return true;
            });
        }
        for (int i = 0; i < 5; i++) {
            UUID duplicateTarget = preReservedIds.get(i);
            mixedTasks.add(() -> {
                ReleaseResult res = allocationService.releaseForMatchLine(duplicateTarget);
                if (res.released()) {
                    releaseWins.incrementAndGet();
                }
                return true;
            });
        }

        var result = ConcurrentTestRunner.runTasks(mixedTasks);
        assertThat(result.failureCount()).isZero();

        BigDecimal expectedReservedQty = new BigDecimal(150 + (reserveWins.get() - releaseWins.get()) * 10);
        BigDecimal expectedReservedAmt = expectedReservedQty.multiply(new BigDecimal("1000"));
        assertCapacityInvariants(
                poLineId,
                expectedReservedQty,
                expectedReservedAmt,
                BigDecimal.ZERO,
                BigDecimal.ZERO
        );

        ReconciliationReport report = reconciliationService.reconcileNow();
        assertThat(report.drifts()).noneMatch(d -> d.poLineId().equals(poLineId));
    }

    @Test
    @DisplayName("lock_timeout kích hoạt khi transaction khác giữ FOR UPDATE quá thời gian cấu hình")
    void lockTimeout_failsFastAndIncrementsMetric() throws Exception {
        PoFixture po = createPoFixture(new BigDecimal("100.0000"), new BigDecimal("1000.0000"));
        UUID poLineId = po.lineIds().get(0);
        double lockWaitBefore = meterRegistry.get(CapacityAllocationServiceImpl.METRIC_LOCK_WAIT).counter().count();

        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseHolder = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<?> holder = executor.submit(() -> transactionTemplate.execute(status -> {
            capacityRepository.findByPoLineIdForUpdate(poLineId).orElseThrow();
            lockAcquired.countDown();
            try {
                releaseHolder.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));

        try {
            assertThat(lockAcquired.await(5, TimeUnit.SECONDS)).isTrue();
            long startNs = System.nanoTime();
            assertThatThrownBy(() -> allocationService.reserve(
                    poLineId, new BigDecimal("10"), new BigDecimal("10000")
            )).isInstanceOf(RuntimeException.class);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);

            assertThat(elapsedMs).isLessThan(4000L);
            double lockWaitAfter = meterRegistry.get(CapacityAllocationServiceImpl.METRIC_LOCK_WAIT).counter().count();
            assertThat(lockWaitAfter).isGreaterThan(lockWaitBefore);
        } finally {
            releaseHolder.countDown();
            holder.get(5, TimeUnit.SECONDS);
            executor.shutdownNow();
        }

        assertCapacityInvariants(
                poLineId,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO
        );
    }

    @Test
    @DisplayName("CapacityReconciliationService không báo lệch khi khác giá hóa đơn, phát hiện đúng khi lệch po_line_capacity")
    void reconciliation_ignoresInvoicePriceDifferenceAndDetectsInjectedDrift() {
        PoFixture po = createPoFixture(new BigDecimal("100.0000"), new BigDecimal("1000.0000"));
        UUID poLineId = po.lineIds().get(0);
        allocationService.reserve(poLineId, new BigDecimal("20"), new BigDecimal("20000"));

        UUID invoiceId = insertInvoiceFixture(po.supplierId(), po.poId());
        UUID invLineId = insertInvoiceLineFixture(invoiceId, 1, poLineId,
                new BigDecimal("20"), new BigDecimal("1050.0000"));
        UUID matchId = insertMatchFixture(invoiceId);
        insertMatchLineFixture(matchId, 1, invLineId, po.poId(), poLineId,
                new BigDecimal("20"), new BigDecimal("1050.0000"), new BigDecimal("1000.0000"), "RESERVED");

        ReconciliationReport cleanReport = reconciliationService.reconcileNow();
        assertThat(cleanReport.drifts()).noneMatch(d -> d.poLineId().equals(poLineId));
        double driftCountBefore = meterRegistry.get(CapacityReconciliationService.METRIC_LAST_DRIFT_COUNT)
                .gauge().value();

        jdbcTemplate.update(
                "UPDATE po_line_capacity SET reserved_qty = reserved_qty + 5 WHERE po_line_id = ?",
                poLineId
        );

        ReconciliationReport driftReport = reconciliationService.reconcileNow();
        assertThat(driftReport.drifts()).anySatisfy(d -> {
            assertThat(d.poLineId()).isEqualTo(poLineId);
            assertThat(d.capacityReservedQty()).isEqualByComparingTo("25.0000");
            assertThat(d.matchLineReservedQty()).isEqualByComparingTo("20.0000");
        });
        assertThat(meterRegistry.get(CapacityReconciliationService.METRIC_LAST_DRIFT_COUNT).gauge().value())
                .isEqualTo(driftCountBefore + 1.0);
    }

    private void assertCapacityInvariants(
            UUID poLineId,
            BigDecimal expectedReservedQty,
            BigDecimal expectedReservedAmt,
            BigDecimal expectedAllocatedQty,
            BigDecimal expectedAllocatedAmt
    ) {
        PoLineCapacity cap = capacityRepository.findByPoLineId(poLineId).orElseThrow();
        assertThat(cap.getOrderedQty()).isGreaterThan(BigDecimal.ZERO);
        assertThat(cap.getAllocatedQty()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        assertThat(cap.getReservedQty()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        assertThat(cap.getAllocatedAmount()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        assertThat(cap.getReservedAmount()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        assertThat(cap.getAllocatedQty().add(cap.getReservedQty())).isLessThanOrEqualTo(cap.getOrderedQty());
        assertThat(cap.getAllocatedAmount().add(cap.getReservedAmount())).isLessThanOrEqualTo(cap.getOrderedAmount());
        assertThat(cap.getReservedQty()).isEqualByComparingTo(expectedReservedQty);
        assertThat(cap.getReservedAmount()).isEqualByComparingTo(expectedReservedAmt);
        assertThat(cap.getAllocatedQty()).isEqualByComparingTo(expectedAllocatedQty);
        assertThat(cap.getAllocatedAmount()).isEqualByComparingTo(expectedAllocatedAmt);
    }

    private PoFixture createPoFixture(BigDecimal... qtyAndUnitPricePairs) {
        Supplier supplier = supplierRepository.saveAndFlush(TestFixtures.supplier().build());
        PurchaseOrder po = new PurchaseOrder(
                "PO-BE3-" + TestFixtures.nextSeq(),
                supplier.getId(),
                LocalDate.now(),
                CurrencyCode.VND
        );
        for (int i = 0; i < qtyAndUnitPricePairs.length; i += 2) {
            int lineNo = (i / 2) + 1;
            po.addLine(new PurchaseOrderLine(
                    lineNo,
                    "ITEM-" + lineNo,
                    "Vật tư BE-3 #" + lineNo,
                    qtyAndUnitPricePairs[i],
                    qtyAndUnitPricePairs[i + 1],
                    BigDecimal.ZERO
            ));
        }
        PurchaseOrder saved = purchaseOrderService.createOrder(po);
        return new PoFixture(
                saved.getId(),
                supplier.getId(),
                saved.getLines().stream().map(PurchaseOrderLine::getId).toList()
        );
    }

    private UUID insertInvoiceFixture(UUID supplierId, UUID poId) {
        UUID invoiceId = UUID.randomUUID();
        String invoiceNumber = "INV-BE3-" + TestFixtures.nextSeq();
        jdbcTemplate.update("""
                INSERT INTO invoice (
                    id, supplier_id, purchase_order_id, invoice_series, invoice_number,
                    issue_date, currency, status, subtotal, vat_amount, total,
                    version, created_at, updated_at
                )
                VALUES (?, ?, ?, '1C26TBE3', ?, ?, 'VND', 'RECEIVED', 0.0000, 0.0000, 0.0000, 0, NOW(), NOW())
                """,
                invoiceId, supplierId, poId, invoiceNumber, Date.valueOf(LocalDate.now())
        );
        return invoiceId;
    }

    private UUID insertInvoiceLineFixture(
            UUID invoiceId,
            int lineNo,
            UUID poLineId,
            BigDecimal qty,
            BigDecimal unitPrice
    ) {
        UUID id = UUID.randomUUID();
        BigDecimal scaledQty = qty.setScale(4, RoundingMode.HALF_UP);
        BigDecimal scaledPrice = unitPrice.setScale(4, RoundingMode.HALF_UP);
        jdbcTemplate.update("""
                INSERT INTO invoice_line (
                    id, invoice_id, po_line_id, line_no, item_code, description,
                    qty, matched_qty, unit_price, vat_rate, created_at, updated_at
                )
                VALUES (?, ?, ?, ?, ?, 'Dòng hóa đơn test BE-3', ?, ?, ?, 0.0000, NOW(), NOW())
                """,
                id, invoiceId, poLineId, lineNo, "ITEM-" + lineNo, scaledQty, scaledQty, scaledPrice
        );
        return id;
    }

    private UUID insertMatchFixture(UUID invoiceId) {
        UUID matchId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO match (
                    id, invoice_id, status, source, allocation_state,
                    overall_confidence, has_variance_exception, proposed_by,
                    version, created_at, updated_at
                )
                VALUES (?, ?, 'PROPOSED', 'MANUAL', 'RESERVED', 1.0000, FALSE, ?, 0, NOW(), NOW())
                """,
                matchId, invoiceId, UUID.randomUUID()
        );
        return matchId;
    }

    private UUID insertMatchLineFixture(
            UUID matchId,
            int lineNo,
            UUID invoiceLineId,
            UUID poId,
            UUID poLineId,
            BigDecimal qty,
            BigDecimal invoiceUnitPrice,
            BigDecimal poUnitPrice,
            String state
    ) {
        UUID id = UUID.randomUUID();
        BigDecimal scaledQty = qty.setScale(4, RoundingMode.HALF_UP);
        BigDecimal scaledInvPrice = invoiceUnitPrice.setScale(4, RoundingMode.HALF_UP);
        BigDecimal scaledPoPrice = poUnitPrice.setScale(4, RoundingMode.HALF_UP);
        BigDecimal matchedAmount = scaledQty.multiply(scaledInvPrice).setScale(4, RoundingMode.HALF_UP);
        jdbcTemplate.update("""
                INSERT INTO match_line (
                    id, match_id, line_no, invoice_line_id, po_id, po_line_id, grn_line_id,
                    match_type, matched_qty, invoice_unit_price, po_unit_price, matched_amount,
                    allocation_state, created_at, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, NULL, 'TWO_WAY', ?, ?, ?, ?, ?, NOW(), NOW())
                """,
                id, matchId, lineNo, invoiceLineId, poId, poLineId,
                scaledQty, scaledInvPrice, scaledPoPrice, matchedAmount, state
        );
        return id;
    }
}