package com.tmw.backend.matchexception;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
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

import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.goodsreceipt.dto.CreateGoodsReceiptRequest;
import com.tmw.backend.goodsreceipt.dto.GoodsReceiptLineRequest;
import com.tmw.backend.goodsreceipt.service.GoodsReceiptService;
import com.tmw.backend.invoice.api.InvoiceInfo;
import com.tmw.backend.invoice.api.InvoiceLineInfo;
import com.tmw.backend.invoice.dto.CreateInvoiceRequest;
import com.tmw.backend.invoice.dto.InvoiceLineRequest;
import com.tmw.backend.invoice.dto.InvoiceResponse;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.invoice.service.InvoiceService;
import com.tmw.backend.masterdata.api.TolerancePolicyInfo;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.entity.TolerancePolicy;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.masterdata.repository.TolerancePolicyRepository;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matchexception.entity.MatchException;
import com.tmw.backend.matchexception.repository.MatchExceptionRepository;
import com.tmw.backend.matching.candidate.CandidateFinder;
import com.tmw.backend.matching.candidate.CandidateSearchCriteria;
import com.tmw.backend.matching.candidate.PoLineCandidateResult;
import com.tmw.backend.matching.service.MatchingExceptionEvaluator;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
class CrossModuleExceptionIntegrationTest {

    private static TolerancePolicyInfo toInfo(TolerancePolicy policy) {
        return new TolerancePolicyInfo(
                policy.getId(),
                policy.isRequireGrn(),
                policy.getQtyTolerancePct(),
                policy.getPriceTolerancePct(),
                policy.getAmountToleranceAbs()
        );
    }

    private static InvoiceInfo toInfo(Invoice inv) {
    return new InvoiceInfo(
            inv.getId(),
            inv.getSupplierId(),
            inv.getInvoiceSeries(),
            inv.getInvoiceNumber(),
            inv.getStatus(),
            inv.getCreatedBy()
    );
}

    private static InvoiceLineInfo toLineInfo(InvoiceLine line) {
        return new InvoiceLineInfo(
                line.getId(),
                line.getLineNo(),
                line.getItemCode(),
                line.getUnitPrice(),
                line.getUnmatchedQty()
        );
    }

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
    private TolerancePolicyRepository policyRepository;

    @Autowired
    private PurchaseOrderService purchaseOrderService;

    @Autowired
    private GoodsReceiptService goodsReceiptService;

    @Autowired
    private InvoiceService invoiceService;

    @Autowired
    private InvoiceRepository invoiceRepository;

    @Autowired
    private CandidateFinder candidateFinder;

    @Autowired
    private MatchingExceptionEvaluator matchingExceptionEvaluator;

    @Autowired
    private MatchExceptionRepository matchExceptionRepository;

    @Test
    @DisplayName("Tích hợp BE-4, BE-5, BE-2 qua ExceptionFactoryService: tạo ngoại lệ chuẩn, chống trùng OPEN và tự động đóng")
    void fullCrossModuleExceptionLifecycle() {
        Supplier supplier = supplierRepository.save(new Supplier(
                "SUP-XMOD-" + UUID.randomUUID().toString().substring(0, 5),
                "NCC Tích Hợp",
                "0106665554",
                "TP. HCM"
        ));

        TolerancePolicy policy = policyRepository.save(new TolerancePolicy(
                "Policy Strict 3-Way",
                supplier,
                null,
                null,
                null,
                new BigDecimal("2.0000"),
                new BigDecimal("1.0000"),
                new BigDecimal("1000.0000"),
                true,
                false
        ));
        TolerancePolicyInfo policyInfo = toInfo(policy);

        // 1. BE-4: Tạo hóa đơn không gắn PO -> tự động sinh MISSING_PO ở cấp header
        InvoiceResponse invRes = invoiceService.create(new CreateInvoiceRequest(
                supplier.getId(),
                null,
                "1C26TXX",
                "0009001",
                LocalDate.of(2026, 11, 15),
                CurrencyCode.VND,
                new BigDecimal("1100000"),
                new BigDecimal("110000"),
                new BigDecimal("1210000"),
                List.of(new InvoiceLineRequest(
                        1,
                        null,
                        "ITEM-XMOD-01",
                        "Thiết bị đo",
                        new BigDecimal("10"),
                        new BigDecimal("110000"),
                        new BigDecimal("0.10")
                ))
        ));

        List<MatchException> afterBe4 = matchExceptionRepository
                .findAllByInvoiceIdAndStatus(invRes.id(), ExceptionStatus.OPEN);
        assertThat(afterBe4).hasSize(1);
        assertThat(afterBe4.get(0).getExceptionType()).isEqualTo(ExceptionType.MISSING_PO);
        assertThat(afterBe4.get(0).getDetails()).containsEntry("missing_document_type", "PURCHASE_ORDER");

        // 2. Tạo PO có đơn giá 100.000 (hóa đơn đang 110.000 -> lệch giá 10% > 1%) nhưng chưa nhập kho GRN
        PurchaseOrder po = new PurchaseOrder(
                "PO-XMOD-" + UUID.randomUUID().toString().substring(0, 5),
                supplier.getId(),
                LocalDate.of(2026, 11, 10),
                com.tmw.backend.purchaseorder.CurrencyCode.VND
        );
        po.addLine(new PurchaseOrderLine(
                1,
                "ITEM-XMOD-01",
                "Thiết bị đo",
                new BigDecimal("10.0000"),
                new BigDecimal("100000.0000"),
                new BigDecimal("0.1000")
        ));
        PurchaseOrder savedPo = purchaseOrderService.createOrder(po);

        // 3. BE-5 + BE-2: Chạy tìm ứng viên & đánh giá ngoại lệ lần 1 -> phát sinh MISSING_GRN
        Invoice loadedInvoice = invoiceRepository.findWithLinesById(invRes.id()).orElseThrow();
        InvoiceInfo invoiceInfo = toInfo(loadedInvoice);
        InvoiceLineInfo invoiceLineInfo = toLineInfo(loadedInvoice.getLines().get(0));

        List<PoLineCandidateResult> candidatesRun1 = candidateFinder.findCandidates(new CandidateSearchCriteria(
                null, null, null,
                supplier.getId(),
                "ITEM-XMOD-01",
                null, null,
                new BigDecimal("110000"),
                new BigDecimal("10"),
                policy.getPriceTolerancePct(),
                policy.getQtyTolerancePct(),
                false,
                10
        ));

        List<MatchExceptionDto> run1Exceptions = matchingExceptionEvaluator.evaluateLineCandidates(
                invoiceInfo,
                invoiceLineInfo,
                UUID.randomUUID(),
                candidatesRun1,
                policyInfo
        );
        assertThat(run1Exceptions).extracting(MatchExceptionDto::exceptionType)
                .containsExactly(ExceptionType.MISSING_GRN);

        // Chạy lặp lại lần 2 -> không tạo thêm bản ghi MISSING_GRN trùng lặp
        matchingExceptionEvaluator.evaluateLineCandidates(
                invoiceInfo,
                invoiceLineInfo,
                UUID.randomUUID(),
                candidatesRun1,
                policyInfo
        );
        long openMissingGrnCount = matchExceptionRepository
                .findAllByInvoiceIdAndStatus(invRes.id(), ExceptionStatus.OPEN).stream()
                .filter(e -> e.getExceptionType() == ExceptionType.MISSING_GRN)
                .count();
        assertThat(openMissingGrnCount).isEqualTo(1);

        // 4. Nhập kho đủ 10 đơn vị qua BE-4 -> chạy lại BE-5 + BE-2 -> phát sinh PRICE_VARIANCE & AMOUNT_VARIANCE
        goodsReceiptService.create(new CreateGoodsReceiptRequest(
                "GRN-XMOD-" + UUID.randomUUID().toString().substring(0, 5),
                savedPo.getId(),
                LocalDate.of(2026, 11, 14),
                "Nhập đủ 10 cái",
                List.of(new GoodsReceiptLineRequest(savedPo.getLines().get(0).getId(), new BigDecimal("10"), null))
        ));

        List<PoLineCandidateResult> candidatesRun2 = candidateFinder.findCandidates(new CandidateSearchCriteria(
                null, null, null,
                supplier.getId(),
                "ITEM-XMOD-01",
                null, null,
                new BigDecimal("110000"),
                new BigDecimal("10"),
                policy.getPriceTolerancePct(),
                policy.getQtyTolerancePct(),
                true,
                10
        ));

        List<MatchExceptionDto> run2Exceptions = matchingExceptionEvaluator.evaluateLineCandidates(
                invoiceInfo,
                invoiceLineInfo,
                UUID.randomUUID(),
                candidatesRun2,
                policyInfo
        );
        assertThat(run2Exceptions).extracting(MatchExceptionDto::exceptionType)
                .containsExactlyInAnyOrder(ExceptionType.PRICE_VARIANCE, ExceptionType.AMOUNT_VARIANCE);

        // 5. Đóng tự động toàn bộ ngoại lệ OPEN khi chốt đối chiếu thành công
        int closedCount = matchingExceptionEvaluator.finalizeCleanInvoiceMatch(invRes.id(), UUID.randomUUID());
        assertThat(closedCount).isEqualTo(4);
        assertThat(matchExceptionRepository.findAllByInvoiceIdAndStatus(invRes.id(), ExceptionStatus.OPEN))
                .isEmpty();
    }
}