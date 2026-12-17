package com.tmw.backend.allocation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.tmw.backend.allocation.api.AllocationCapacityExceededException;
import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.allocation.api.CapacitySnapshot;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.purchaseorder.CurrencyCode;
import com.tmw.backend.purchaseorder.PoStatus;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.repository.PurchaseOrderRepository;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
class CapacityConcurrency30ThreadsIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void registerPgProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private SupplierRepository supplierRepository;

    @Autowired
    private PurchaseOrderService purchaseOrderService;

    @Autowired
    private PurchaseOrderRepository purchaseOrderRepository;

    @Autowired
    private CapacityAllocationService capacityAllocationService;

    @Test
    @DisplayName("Concurrency 30 luồng: reserve cùng 1 dòng PO (ordered=100, mỗi luồng 10) -> chỉ 10 luồng thành công, bất biến giữ vững")
    void thirtyThreadsReserveSameLine_maintainsCapacityInvariants() throws Exception {
        Supplier supplier = supplierRepository.save(new Supplier(
                "SUP-CONC-" + UUID.randomUUID().toString().substring(0, 6),
                "NCC Concurrency Test",
                "0109998881",
                "TP. HCM"
        ));

        PurchaseOrder po = new PurchaseOrder(
                "PO-CONC-" + UUID.randomUUID().toString().substring(0, 6),
                supplier.getId(),
                LocalDate.now(),
                CurrencyCode.VND
        );
        PurchaseOrderLine line = new PurchaseOrderLine(
                1,
                "ITEM-CONC-01",
                "Thiết bị kiểm thử đồng thời",
                new BigDecimal("100.0000"),
                new BigDecimal("10000.0000"),
                new BigDecimal("0.1000")
        );
        po.addLine(line);
        PurchaseOrder savedPo = purchaseOrderService.createOrder(po);
        UUID poLineId = savedPo.getLines().get(0).getId();

        int threads = 30;
        BigDecimal qtyPerThread = new BigDecimal("10.0000");
        BigDecimal amountPerThread = new BigDecimal("100000.0000");

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger exceededCount = new AtomicInteger(0);
        List<Throwable> unexpectedErrors = new ArrayList<>();
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            Callable<Void> task = () -> {
                ready.countDown();
                start.await();
                try {
                    capacityAllocationService.reserve(poLineId, qtyPerThread, amountPerThread, false);
                    successCount.incrementAndGet();
                } catch (AllocationCapacityExceededException ex) {
                    exceededCount.incrementAndGet();
                } catch (Throwable t) {
                    synchronized (unexpectedErrors) {
                        unexpectedErrors.add(t);
                    }
                }
                return null;
            };
            futures.add(pool.submit(task));
        }

        ready.await();
        start.countDown();

        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();

        assertThat(unexpectedErrors).isEmpty();
        assertThat(successCount.get()).isEqualTo(10);
        assertThat(exceededCount.get()).isEqualTo(20);

        CapacitySnapshot finalSnapshot = capacityAllocationService.getSnapshot(poLineId);
        // Kiểm tra bất biến: allocated + reserved <= ordered
        assertThat(finalSnapshot.allocatedQty().add(finalSnapshot.reservedQty()))
                .isEqualByComparingTo(finalSnapshot.orderedQty());
        assertThat(finalSnapshot.reservedQty()).isEqualByComparingTo("100.0000");
        assertThat(finalSnapshot.remainingQty()).isEqualByComparingTo("0.0000");
        assertThat(finalSnapshot.reservedAmount()).isEqualByComparingTo("1000000.0000");
        assertThat(finalSnapshot.remainingAmount()).isEqualByComparingTo("0.0000");
    }

    @Test
    @DisplayName("Vế GRN trong reserve & PoStatusUpdater: chặn reserve vượt received_qty khi require_grn = true và tự cập nhật trạng thái PO")
    void reserveWithRequireGrnAndPoStatusUpdater_enforcesReceivedQtyAndUpdatesStatus() {
        Supplier supplier = supplierRepository.save(new Supplier(
                "SUP-GRN-" + UUID.randomUUID().toString().substring(0, 6),
                "NCC GRN Gate Test",
                "0109998882",
                "TP. HCM"
        ));

        PurchaseOrder po = new PurchaseOrder(
                "PO-GRN-" + UUID.randomUUID().toString().substring(0, 6),
                supplier.getId(),
                LocalDate.now(),
                CurrencyCode.VND
        );
        PurchaseOrderLine line = new PurchaseOrderLine(
                1,
                "ITEM-GRN-01",
                "Hàng kiểm soát GRN",
                new BigDecimal("100.0000"),
                new BigDecimal("10000.0000"),
                new BigDecimal("0.1000")
        );
        po.addLine(line);
        PurchaseOrder savedPo = purchaseOrderService.createOrder(po);
        UUID poLineId = savedPo.getLines().get(0).getId();

        // 1. Chưa có GRN (received = 0) mà require_grn = true -> bị chặn
        assertThatThrownBy(() -> capacityAllocationService.reserve(
                poLineId, new BigDecimal("30"), new BigDecimal("300000"), true
        )).isInstanceOf(AllocationCapacityExceededException.class);

        // 2. Nhập kho 40 đơn vị qua addReceived
        CapacitySnapshot afterGrn = capacityAllocationService.addReceived(
                poLineId, new BigDecimal("40"), new BigDecimal("400000")
        );
        assertThat(afterGrn.receivedQty()).isEqualByComparingTo("40.0000");

        // 3. Reserve 40 -> thành công; reserve thêm 1 -> vượt received_qty nên bị chặn
        capacityAllocationService.reserve(poLineId, new BigDecimal("40"), new BigDecimal("400000"), true);
        assertThatThrownBy(() -> capacityAllocationService.reserve(
                poLineId, new BigDecimal("1"), new BigDecimal("10000"), true
        )).isInstanceOf(AllocationCapacityExceededException.class);

        // 4. Confirm 40 -> PoStatusUpdater tự động chuyển PO từ OPEN sang PARTIALLY_INVOICED
        capacityAllocationService.confirm(poLineId, new BigDecimal("40"), new BigDecimal("400000"));
        PurchaseOrder afterPartialConfirm = purchaseOrderRepository.findById(savedPo.getId()).orElseThrow();
        assertThat(afterPartialConfirm.getStatus()).isEqualTo(PoStatus.PARTIALLY_INVOICED);

        // 5. Nhận nốt 60, reserve 60 và confirm 60 -> PO tự động chuyển sang FULLY_INVOICED
        capacityAllocationService.addReceived(poLineId, new BigDecimal("60"), new BigDecimal("600000"));
        capacityAllocationService.reserve(poLineId, new BigDecimal("60"), new BigDecimal("600000"), true);
        capacityAllocationService.confirm(poLineId, new BigDecimal("60"), new BigDecimal("600000"));

        PurchaseOrder afterFullConfirm = purchaseOrderRepository.findById(savedPo.getId()).orElseThrow();
        assertThat(afterFullConfirm.getStatus()).isEqualTo(PoStatus.FULLY_INVOICED);
    }
}