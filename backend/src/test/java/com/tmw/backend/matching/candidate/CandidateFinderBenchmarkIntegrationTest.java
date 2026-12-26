package com.tmw.backend.matching.candidate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.goodsreceipt.entity.GoodsReceipt;
import com.tmw.backend.goodsreceipt.entity.GoodsReceiptLine;
import com.tmw.backend.goodsreceipt.repository.GoodsReceiptRepository;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.matching.api.MatchSource;
import com.tmw.backend.matching.api.MatchType;
import com.tmw.backend.matching.entity.Match;
import com.tmw.backend.matching.entity.MatchLine;
import com.tmw.backend.matching.repository.MatchProposalRepository;
import com.tmw.backend.purchaseorder.CurrencyCode;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
class CandidateFinderBenchmarkIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CandidateFinderBenchmarkIntegrationTest.class);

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
    private GoodsReceiptRepository goodsReceiptRepository;

    @Autowired
    private CapacityAllocationService capacityAllocationService;

    @Autowired
    private MatchProposalRepository matchProposalRepository;

    @Autowired
    private InvoiceRepository invoiceRepository;

    @Autowired
    private CandidateFinder candidateFinder;

    @Test
    @DisplayName("Benchmark 1.000 PO: đo thời gian truy vấn CandidateFinder và kiểm tra xếp hạng, hạn mức PO, số lượng GRN còn lại")
    void findCandidates_on1000PurchaseOrders_fastAndAccurate() {
        Supplier targetSupplier = supplierRepository.save(new Supplier(
                "SUP-BENCH-01",
                "Nhà cung cấp Benchmark Chính",
                "0101112223",
                "TP. HCM"
        ));
        Supplier otherSupplier = supplierRepository.save(new Supplier(
                "SUP-BENCH-02",
                "Nhà cung cấp Nhiễu",
                "0101112224",
                "Hà Nội"
        ));

        int totalPos = 1_000;
        LocalDate baseDate = LocalDate.of(2026, 1, 1);
        UUID targetPoIdForExactLookup = null;
        String targetPoNumber = null;

        // Nạp 1.000 PO (mỗi PO gồm 2 dòng = 2.000 PO lines) + GRN cho các PO của targetSupplier
        for (int i = 0; i < totalPos; i++) {
            boolean isTargetSupplier = (i % 5 == 0); // 200 PO thuộc targetSupplier
            UUID supId = isTargetSupplier ? targetSupplier.getId() : otherSupplier.getId();
            String poNumber = String.format("PO-BENCH-%04d", i);
            LocalDate orderDate = baseDate.plusDays(i % 300);

            PurchaseOrder po = new PurchaseOrder(poNumber, supId, orderDate, CurrencyCode.VND);
            po.addLine(new PurchaseOrderLine(
                    1,
                    isTargetSupplier ? "ITEM-TARGET-01" : "ITEM-OTHER-" + (i % 20),
                    "Vật tư dòng 1",
                    new BigDecimal("100.0000"),
                    new BigDecimal("50000.0000"),
                    new BigDecimal("0.1000")
            ));
            po.addLine(new PurchaseOrderLine(
                    2,
                    "ITEM-COMMON-02",
                    "Vật tư dòng 2",
                    new BigDecimal("50.0000"),
                    new BigDecimal("20000.0000"),
                    new BigDecimal("0.1000")
            ));

            PurchaseOrder savedPo = purchaseOrderService.createOrder(po);

            if (isTargetSupplier) {
                PurchaseOrderLine line1 = savedPo.getLines().get(0);

                // Tạo GRN nhập 70/100 đơn vị cho dòng 1
                GoodsReceipt grn = new GoodsReceipt(
                        String.format("GRN-BENCH-%04d", i),
                        savedPo.getId(),
                        orderDate.plusDays(2),
                        "Nhập kho kiểm thử",
                        UUID.randomUUID()
                );
                GoodsReceiptLine grnLine = new GoodsReceiptLine(line1.getId(), new BigDecimal("70.0000"), null);
                grn.addLine(grnLine, savedPo.getId());
                GoodsReceipt savedGrn = goodsReceiptRepository.saveAndFlush(grn);
                capacityAllocationService.addReceived(
                        line1.getId(),
                        new BigDecimal("70.0000"),
                        new BigDecimal("3500000.0000")
                );

                // Trên PO đầu tiên của targetSupplier (i = 0), giả lập đã giữ chỗ & match 20 đơn vị
                if (i == 0) {
                    targetPoIdForExactLookup = savedPo.getId();
                    targetPoNumber = savedPo.getPoNumber();

                    UUID savedGrnLineId = savedGrn.getLines().get(0).getId();
                    capacityAllocationService.reserve(
                            line1.getId(),
                            new BigDecimal("20.0000"),
                            new BigDecimal("1000000.0000"),
                            true
                    );

                    Invoice existingInvoice = new Invoice(
                            targetSupplier.getId(),
                            savedPo.getId(),
                            "1C26TBM",
                            "BM-000001",
                            orderDate.plusDays(3),
                            com.tmw.backend.common.enums.CurrencyCode.VND,
                            UUID.randomUUID()
                    );
                    InvoiceLine existingInvLine = new InvoiceLine(
                            1,
                            line1.getId(),
                            "ITEM-TARGET-01",
                            "Vật tư benchmark",
                            new BigDecimal("20.0000"),
                            new BigDecimal("50000.0000"),
                            new BigDecimal("0.1000")
                    );
                    existingInvoice.addLine(existingInvLine);
                    Invoice savedInvoice = invoiceRepository.saveAndFlush(existingInvoice);
                    UUID savedInvLineId = savedInvoice.getLines().get(0).getId();

                    Match existingMatch = new Match(
                            savedInvoice.getId(),
                            MatchSource.AUTO,
                            null,
                            new BigDecimal("0.9500"),
                            UUID.randomUUID()
                    );
                    existingMatch.addLine(new MatchLine(
                            savedInvLineId,
                            savedPo.getId(),
                            line1.getId(),
                            savedGrnLineId,
                            MatchType.THREE_WAY,
                            new BigDecimal("20.0000"),
                            new BigDecimal("50000.0000"),
                            new BigDecimal("50000.0000")
                    ));
                    matchProposalRepository.saveAndFlush(existingMatch);
                }
            }
        }

        // 1. Kiểm tra tính chính xác của số dư hạn mức PO & số lượng GRN còn lại trên PO-BENCH-0000
        List<PoLineCandidateResult> exactResults = candidateFinder.findCandidates(new CandidateSearchCriteria(
                targetPoIdForExactLookup,
                targetPoNumber,
                null,
                targetSupplier.getId(),
                "ITEM-TARGET-01",
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31),
                new BigDecimal("50000.0000"),
                new BigDecimal("40.0000"),
                new BigDecimal("2.0000"),
                new BigDecimal("5.0000"),
                true,
                10
        ));

        assertThat(exactResults).hasSize(1);
        PoLineCandidateResult top = exactResults.get(0);
        // Ordered = 100, Reserved = 20 -> Remaining PO Capacity = 80
        assertThat(top.remainingCapacityQty()).isEqualByComparingTo("80.0000");
        // Received GRN = 70, Active MatchLine = 20 -> Remaining GRN Qty = 50
        assertThat(top.remainingGrnQty()).isEqualByComparingTo("50.0000");
        assertThat(top.confidence().overallScore()).isEqualByComparingTo("1.0000");

        // 2. Warm-up + đo benchmark 30 lần truy vấn diện rộng theo supplier_id + item_code + khoảng ngày trên 1.000 PO
        CandidateSearchCriteria broadCriteria = new CandidateSearchCriteria(
                null,
                null,
                null,
                targetSupplier.getId(),
                "ITEM-TARGET-01",
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 11, 1),
                new BigDecimal("50000.0000"),
                new BigDecimal("30.0000"),
                new BigDecimal("2.0000"),
                new BigDecimal("5.0000"),
                true,
                20
        );

        for (int w = 0; w < 5; w++) {
            candidateFinder.findCandidates(broadCriteria);
        }

        int iterations = 30;
        List<Double> durationsMs = new ArrayList<>(iterations);
        for (int run = 0; run < iterations; run++) {
            long startNs = System.nanoTime();
            List<PoLineCandidateResult> candidates = candidateFinder.findCandidates(broadCriteria);
            long elapsedNs = System.nanoTime() - startNs;

            assertThat(candidates).hasSize(20);
            // Xác minh thứ tự xếp hạng không tăng dần theo overallScore
            for (int k = 1; k < candidates.size(); k++) {
                assertThat(candidates.get(k - 1).confidence().overallScore())
                        .isGreaterThanOrEqualTo(candidates.get(k).confidence().overallScore());
            }
            durationsMs.add(elapsedNs / 1_000_000.0);
        }

        Collections.sort(durationsMs);
        double avgMs = durationsMs.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        double p50Ms = durationsMs.get(iterations / 2);
        double p95Ms = durationsMs.get((int) (iterations * 0.95));

        log.info(
                "Benchmark CandidateFinder (1.000 PO / 2.000 dòng): avg={} ms, p50={} ms, p95={} ms",
                String.format("%.2f", avgMs),
                String.format("%.2f", p50Ms),
                String.format("%.2f", p95Ms)
        );

        assertThat(p95Ms).isLessThan(250.0);
    }
}