package com.tmw.backend.matching;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.goodsreceipt.dto.CreateGoodsReceiptRequest;
import com.tmw.backend.goodsreceipt.dto.GoodsReceiptLineRequest;
import com.tmw.backend.goodsreceipt.service.GoodsReceiptService;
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
import com.tmw.backend.masterdata.repository.TolerancePolicyRepository;
import com.tmw.backend.masterdata.service.TolerancePolicyService;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.repository.MatchExceptionRepository;
import com.tmw.backend.matching.api.AllocationState;
import com.tmw.backend.matching.api.MatchSource;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.matching.dto.MatchRunResponse;
import com.tmw.backend.matching.service.MatchRunService;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;
import com.tmw.backend.testinfra.PostgresContainerBase;

@SpringBootTest
class MatchRunIntegrationTest extends PostgresContainerBase {

    @Autowired private SupplierRepository supplierRepository;
    @Autowired private TolerancePolicyRepository policyRepository;
    @Autowired private PurchaseOrderService purchaseOrderService;
    @Autowired private GoodsReceiptService goodsReceiptService;
    @Autowired private InvoiceService invoiceService;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private CapacityAllocationService capacityAllocationService;
    @Autowired private MatchExceptionRepository matchExceptionRepository;
    @Autowired private MatchRunService matchRunService;
    @Autowired private TolerancePolicyService tolerancePolicyService;

    @Test
    @DisplayName("1. Khớp hoàn hảo (3-way) -> AUTO Match, confidence > 0, hóa đơn MATCHED, đóng MISSING_PO cũ")
    void perfectMatch_transitionsToMatched() {
        Supplier supplier = createSupplierWithPolicy(true, "2.0000", "1.0000", "1000.0000");
        PurchaseOrder po = createPo(supplier.getId(), "ITEM-PERF", "10.0000", "100000.0000", LocalDate.of(2026, 11, 1));
        receiveGrn(po, po.getLines().get(0).getId(), "10.0000", LocalDate.of(2026, 11, 3));

        InvoiceResponse inv = createInvoice(supplier.getId(), List.of(
                new InvoiceLineRequest(1, null, "ITEM-PERF", "Hàng khớp chuẩn",
                        new BigDecimal("10"), new BigDecimal("100000"), new BigDecimal("0.10"))
        ));

        MatchRunResponse result = matchRunService.runAutoMatch(inv.id(), UUID.randomUUID());

        assertThat(result.invoiceStatus()).isEqualTo(InvoiceStatus.MATCHED);
        assertThat(result.match()).isNotNull();
        assertThat(result.match().source()).isEqualTo(MatchSource.AUTO);
        assertThat(result.match().status()).isEqualTo(MatchStatus.PROPOSED);
        assertThat(result.match().allocationState()).isEqualTo(AllocationState.RESERVED);
        assertThat(result.match().overallConfidence()).isGreaterThan(BigDecimal.ZERO);
        assertThat(result.exceptions()).isEmpty();
        assertThat(matchExceptionRepository.findAllByInvoiceIdAndStatus(inv.id(), ExceptionStatus.OPEN)).isEmpty();

        Invoice reloaded = invoiceRepository.findWithLinesById(inv.id()).orElseThrow();
        assertThat(reloaded.getLines().get(0).getMatchedQty()).isEqualByComparingTo("10.0000");
        assertThat(capacityAllocationService.getSnapshot(po.getLines().get(0).getId()).reservedQty())
                .isEqualByComparingTo("10.0000");
    }

    @Test
    @DisplayName("2. Lệch giá ngoài dung sai -> vẫn đặt chỗ theo poUnitPrice, sinh PRICE_VARIANCE/AMOUNT_VARIANCE, hóa đơn EXCEPTION")
    void priceVarianceOutsideTolerance_reservesAtPoPriceAndMarksException() {
        Supplier supplier = createSupplierWithPolicy(true, "2.0000", "1.0000", "1000.0000");
        PurchaseOrder po = createPo(supplier.getId(), "ITEM-PRICE", "10.0000", "100000.0000", LocalDate.of(2026, 11, 1));
        receiveGrn(po, po.getLines().get(0).getId(), "10.0000", LocalDate.of(2026, 11, 3));

        // Giá hóa đơn 110.000 (+10% > ngưỡng 1%)
        InvoiceResponse inv = createInvoice(supplier.getId(), List.of(
                new InvoiceLineRequest(1, null, "ITEM-PRICE", "Hàng lệch giá",
                        new BigDecimal("10"), new BigDecimal("110000"), new BigDecimal("0.10"))
        ));

        MatchRunResponse result = matchRunService.runAutoMatch(inv.id(), UUID.randomUUID());

        assertThat(result.invoiceStatus()).isEqualTo(InvoiceStatus.EXCEPTION);
        assertThat(result.match()).isNotNull();
        assertThat(result.match().hasVarianceException()).isTrue();
        assertThat(result.exceptions())
                .extracting("exceptionType")
                .contains(ExceptionType.PRICE_VARIANCE, ExceptionType.AMOUNT_VARIANCE);
        // Xác nhận reserved_amount được giữ theo giá PO (1.000.000), không phải giá hóa đơn (1.100.000)
        assertThat(capacityAllocationService.getSnapshot(po.getLines().get(0).getId()).reservedAmount())
                .isEqualByComparingTo("1000000.0000");
    }

    @Test
    @DisplayName("3. Thiếu GRN ở chế độ 3-way -> sinh MISSING_GRN (không nhầm sang MISSING_PO), hóa đơn EXCEPTION")
    void missingGrn_createsMissingGrnAndMarksException() {
        Supplier supplier = createSupplierWithPolicy(true, "2.0000", "1.0000", "1000.0000");
        PurchaseOrder po = createPo(supplier.getId(), "ITEM-NOGRN", "10.0000", "100000.0000", LocalDate.of(2026, 11, 1));

        InvoiceResponse inv = createInvoice(supplier.getId(), List.of(
                new InvoiceLineRequest(1, null, "ITEM-NOGRN", "Chưa nhập kho",
                        new BigDecimal("10"), new BigDecimal("100000"), new BigDecimal("0.10"))
        ));

        MatchRunResponse result = matchRunService.runAutoMatch(inv.id(), UUID.randomUUID());

        assertThat(result.invoiceStatus()).isEqualTo(InvoiceStatus.EXCEPTION);
        assertThat(result.match()).isNull();
        assertThat(result.missingGrnCount()).isEqualTo(1);
        assertThat(result.missingPoCount()).isZero();
        assertThat(capacityAllocationService.getSnapshot(po.getLines().get(0).getId()).reservedQty())
                .isEqualByComparingTo("0.0000");
    }

    @Test
    @DisplayName("4. Vượt hạn mức trên dòng 1 -> tạo CAPACITY_EXCEEDED và vẫn xử lý tiếp dòng 2 bình thường (không vỡ tx PG)")
    void capacityExceeded_recordsExceptionAndContinuesRemainingLines() {
        Supplier supplier = createSupplierWithPolicy(true, "2.0000", "1.0000", "1000.0000");
        PurchaseOrder po1 = createPo(supplier.getId(), "ITEM-CAP1", "10.0000", "100000.0000", LocalDate.of(2026, 11, 1));
        PurchaseOrder po2 = createPo(supplier.getId(), "ITEM-CAP2", "5.0000", "50000.0000", LocalDate.of(2026, 11, 1));
        UUID poLine1 = po1.getLines().get(0).getId();
        UUID poLine2 = po2.getLines().get(0).getId();

        receiveGrn(po1, poLine1, "10.0000", LocalDate.of(2026, 11, 2));
        receiveGrn(po2, poLine2, "5.0000", LocalDate.of(2026, 11, 2));

        // Hóa đơn khác đã chiếm trước 6/10 trên PO-1 -> chỉ còn lại 4
        capacityAllocationService.reserve(poLine1, new BigDecimal("6.0000"), new BigDecimal("600000.0000"), true);

        InvoiceResponse inv = createInvoice(supplier.getId(), List.of(
                new InvoiceLineRequest(1, null, "ITEM-CAP1", "Dòng vượt hạn mức",
                        new BigDecimal("6"), new BigDecimal("100000"), new BigDecimal("0.10")),
                new InvoiceLineRequest(2, null, "ITEM-CAP2", "Dòng đủ hạn mức",
                        new BigDecimal("5"), new BigDecimal("50000"), new BigDecimal("0.10"))
        ));

        MatchRunResponse result = matchRunService.runAutoMatch(inv.id(), UUID.randomUUID());

        assertThat(result.invoiceStatus()).isEqualTo(InvoiceStatus.EXCEPTION);
        assertThat(result.capacityExceededCount()).isEqualTo(1);
        assertThat(result.reservedPairCount()).isEqualTo(1);
        assertThat(result.match()).isNotNull();
        assertThat(result.match().lines()).hasSize(1);
        assertThat(result.match().lines().get(0).poLineId()).isEqualTo(poLine2);

        // PO-1 vẫn giữ nguyên 6.0000, PO-2 đặt chỗ đủ 5.0000
        assertThat(capacityAllocationService.getSnapshot(poLine1).reservedQty()).isEqualByComparingTo("6.0000");
        assertThat(capacityAllocationService.getSnapshot(poLine2).reservedQty()).isEqualByComparingTo("5.0000");

        Invoice reloaded = invoiceRepository.findWithLinesById(inv.id()).orElseThrow();
        assertThat(reloaded.getLines().stream().filter(l -> l.getLineNo() == 1).findFirst().orElseThrow().getMatchedQty())
                .isEqualByComparingTo("0.0000");
        assertThat(reloaded.getLines().stream().filter(l -> l.getLineNo() == 2).findFirst().orElseThrow().getMatchedQty())
                .isEqualByComparingTo("5.0000");
    }

    @Test
    @DisplayName("5. Nhiều GRN từng phần (giao hàng nhiều đợt) -> 1 dòng hóa đơn chia FIFO vào 2 GRN của cùng PO line")
    void multiplePartialGrns_splitsAcrossBothGrnLinesFifo() {
        Supplier supplier = createSupplierWithPolicy(true, "2.0000", "1.0000", "1000.0000");
        PurchaseOrder po = createPo(supplier.getId(), "ITEM-MGRN", "10.0000", "100000.0000", LocalDate.of(2026, 11, 1));
        UUID poLineId = po.getLines().get(0).getId();

        receiveGrn(po, poLineId, "4.0000", LocalDate.of(2026, 11, 2));
        receiveGrn(po, poLineId, "6.0000", LocalDate.of(2026, 11, 5));

        InvoiceResponse inv = createInvoice(supplier.getId(), List.of(
                new InvoiceLineRequest(1, null, "ITEM-MGRN", "Giao 2 đợt 4+6",
                        new BigDecimal("10"), new BigDecimal("100000"), new BigDecimal("0.10"))
        ));

        MatchRunResponse result = matchRunService.runAutoMatch(inv.id(), UUID.randomUUID());

        assertThat(result.invoiceStatus()).isEqualTo(InvoiceStatus.MATCHED);
        assertThat(result.match()).isNotNull();
        assertThat(result.match().lines()).hasSize(2);
        assertThat(result.match().lines())
                .extracting("matchedQty")
                .usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .containsExactly(new BigDecimal("4.0000"), new BigDecimal("6.0000"));
        assertThat(capacityAllocationService.getSnapshot(poLineId).reservedQty()).isEqualByComparingTo("10.0000");
    }

    @Test
    @DisplayName("6. Một hóa đơn nhiều PO (1-n) -> 1 dòng hóa đơn qty 10 ghép FIFO sang PO-1 (6) và PO-2 (4)")
    void oneInvoiceMultiplePos_allocatesAcrossBothPos() {
        Supplier supplier = createSupplierWithPolicy(true, "2.0000", "1.0000", "1000.0000");
        PurchaseOrder po1 = createPo(supplier.getId(), "ITEM-1N", "6.0000", "100000.0000", LocalDate.of(2026, 11, 1));
        PurchaseOrder po2 = createPo(supplier.getId(), "ITEM-1N", "4.0000", "100000.0000", LocalDate.of(2026, 11, 3));
        receiveGrn(po1, po1.getLines().get(0).getId(), "6.0000", LocalDate.of(2026, 11, 2));
        receiveGrn(po2, po2.getLines().get(0).getId(), "4.0000", LocalDate.of(2026, 11, 4));

        InvoiceResponse inv = createInvoice(supplier.getId(), List.of(
                new InvoiceLineRequest(1, null, "ITEM-1N", "Ghép 2 PO",
                        new BigDecimal("10"), new BigDecimal("100000"), new BigDecimal("0.10"))
        ));

        MatchRunResponse result = matchRunService.runAutoMatch(inv.id(), UUID.randomUUID());

        assertThat(result.invoiceStatus()).isEqualTo(InvoiceStatus.MATCHED);
        assertThat(result.match()).isNotNull();
        assertThat(result.match().lines()).hasSize(2);
        assertThat(result.match().lines()).extracting("poId")
                .containsExactlyInAnyOrder(po1.getId(), po2.getId());
        assertThat(capacityAllocationService.getSnapshot(po1.getLines().get(0).getId()).reservedQty())
                .isEqualByComparingTo("6.0000");
        assertThat(capacityAllocationService.getSnapshot(po2.getLines().get(0).getId()).reservedQty())
                .isEqualByComparingTo("4.0000");
    }

    @Test
    @DisplayName("Bonus (n-1): nhiều dòng hóa đơn cùng trỏ vào 1 PO line -> sổ cái cục bộ ngăn đặt trùng")
    void manyInvoiceLinesToOnePo_tracksLocalLedgerCorrectly() {
        Supplier supplier = createSupplierWithPolicy(true, "2.0000", "1.0000", "1000.0000");
        PurchaseOrder po = createPo(supplier.getId(), "ITEM-N1", "10.0000", "100000.0000", LocalDate.of(2026, 11, 1));
        UUID poLineId = po.getLines().get(0).getId();
        receiveGrn(po, poLineId, "10.0000", LocalDate.of(2026, 11, 2));

        InvoiceResponse inv = createInvoice(supplier.getId(), List.of(
                new InvoiceLineRequest(1, null, "ITEM-N1", "Lô 1",
                        new BigDecimal("6"), new BigDecimal("100000"), new BigDecimal("0.10")),
                new InvoiceLineRequest(2, null, "ITEM-N1", "Lô 2",
                        new BigDecimal("4"), new BigDecimal("100000"), new BigDecimal("0.10"))
        ));

        MatchRunResponse result = matchRunService.runAutoMatch(inv.id(), UUID.randomUUID());

        assertThat(result.invoiceStatus()).isEqualTo(InvoiceStatus.MATCHED);
        assertThat(result.match().lines()).hasSize(2);
        assertThat(capacityAllocationService.getSnapshot(poLineId).reservedQty()).isEqualByComparingTo("10.0000");
    }

    // ==================== Helpers ====================

    private Supplier createSupplierWithPolicy(boolean requireGrn, String qtyTol, String priceTol, String amtTol) {
    String tag = UUID.randomUUID().toString().substring(0, 6);
    String tax = "04" + String.format("%08d", Math.abs(UUID.randomUUID().hashCode()) % 100_000_000);
    Supplier supplier = supplierRepository.save(new Supplier("SUP-MR-" + tag, "NCC " + tag, tax, "TP. HCM"));
    tolerancePolicyService.create(new TolerancePolicyRequest(
            "Policy-" + tag,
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

    private PurchaseOrder createPo(UUID supplierId, String itemCode, String qty, String unitPrice, LocalDate date) {
        String poNo = "PO-MR-" + UUID.randomUUID().toString().substring(0, 6);
        PurchaseOrder po = new PurchaseOrder(poNo, supplierId, date, com.tmw.backend.purchaseorder.CurrencyCode.VND);
        po.addLine(new PurchaseOrderLine(1, itemCode, "Hàng " + itemCode,
                new BigDecimal(qty), new BigDecimal(unitPrice), new BigDecimal("0.1000")));
        return purchaseOrderService.createOrder(po);
    }

    private void receiveGrn(PurchaseOrder po, UUID poLineId, String qty, LocalDate date) {
        String grnNo = "GRN-MR-" + UUID.randomUUID().toString().substring(0, 6);
        goodsReceiptService.create(new CreateGoodsReceiptRequest(
                grnNo, po.getId(), date, "Nhập kho test BE-5",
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
                supplierId, null, "1C26TMR",
                "INV-" + UUID.randomUUID().toString().substring(0, 8),
                LocalDate.of(2026, 11, 15),
                CurrencyCode.VND,
                subtotal, vat, total, lines
        ));
    }
}