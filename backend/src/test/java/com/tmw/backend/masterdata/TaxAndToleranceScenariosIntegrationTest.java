package com.tmw.backend.masterdata;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.audit.api.AuditContextHolder;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.goodsreceipt.entity.GoodsReceipt;
import com.tmw.backend.goodsreceipt.entity.GoodsReceiptLine;
import com.tmw.backend.goodsreceipt.repository.GoodsReceiptRepository;
import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.identity.domain.Role;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.masterdata.api.TaxCheckApi;
import com.tmw.backend.masterdata.api.TaxCheckApi.LineVat;
import com.tmw.backend.masterdata.api.ToleranceEvaluation;
import com.tmw.backend.masterdata.api.ToleranceEvaluationApi;
import com.tmw.backend.masterdata.config.PolicyCacheConfig;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.entity.TolerancePolicy;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.masterdata.repository.TolerancePolicyRepository;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matching.dto.ManualMatchRequest;
import com.tmw.backend.matching.dto.ManualMatchRequest.ManualAllocationLineRequest;
import com.tmw.backend.matching.dto.MatchProposalResponse;
import com.tmw.backend.matching.entity.Match;
import com.tmw.backend.matching.repository.MatchProposalRepository;
import com.tmw.backend.matching.service.ManualMatchService;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;
import com.tmw.backend.testinfra.PostgresContainerBase;
import com.tmw.backend.testinfra.TestFixtures;

@SpringBootTest
class TaxAndToleranceScenariosIntegrationTest extends PostgresContainerBase {

    @Autowired
    private TaxCheckApi taxCheckApi;
    @Autowired
    private ToleranceEvaluationApi toleranceApi;
    @Autowired
    private SupplierRepository supplierRepository;
    @Autowired
    private TolerancePolicyRepository policyRepository;
    @Autowired
    private CacheManager cacheManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private PurchaseOrderService purchaseOrderService;
    @Autowired
    private GoodsReceiptRepository goodsReceiptRepository;
    @Autowired
    private InvoiceRepository invoiceRepository;
    @Autowired
    private CapacityAllocationService capacityAllocationService;
    @Autowired
    private ManualMatchService manualMatchService;
    @Autowired
    private MatchProposalRepository matchProposalRepository;

    private Supplier supplier;
    private String category;

    @BeforeEach
    void setUp() {
        supplier = supplierRepository.saveAndFlush(TestFixtures.supplier().build());
        category = "CAT-" + TestFixtures.nextSeq();
        AuthenticatedUser principal = new AuthenticatedUser(UUID.randomUUID(), "be2_matcher", Set.of(Role.MATCHER));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        AuditContextHolder.clear();
    }

    private void clearPolicyCache() {
        var cache = cacheManager.getCache(PolicyCacheConfig.TOLERANCE_POLICIES);
        if (cache != null) {
            cache.clear();
        }
    }

    private List<LineVat> line(UUID invLine, UUID poLine, String inv, String po) {
        return List.of(new LineVat(invLine, poLine, new BigDecimal(inv), new BigDecimal(po)));
    }

    @Test
    void correctTaxCreatesNoException() {
        var result = taxCheckApi.checkAndRecord(UUID.randomUUID(), null, supplier.getId(),
                supplier.getTaxCode(), line(UUID.randomUUID(), UUID.randomUUID(), "0.1000", "0.1000"));
        assertThat(result).isEmpty();
    }

    @Test
    void taxCodeWithWhitespaceMatchesNormalizedSupplierTaxCode() {
        String padded = " " + supplier.getTaxCode().substring(0, 4) + " " + supplier.getTaxCode().substring(4) + " ";
        var result = taxCheckApi.checkAndRecord(UUID.randomUUID(), null, supplier.getId(),
                padded, line(UUID.randomUUID(), UUID.randomUUID(), "0.1000", "0.1000"));
        assertThat(result).isEmpty();
    }

    @Test
    void wrongVatRateCreatesOpenTaxRateException() {
        UUID invoiceId = UUID.randomUUID();
        UUID invLine = UUID.randomUUID();
        UUID poLine = UUID.randomUUID();
        List<MatchExceptionDto> result = taxCheckApi.checkAndRecord(invoiceId, null, supplier.getId(),
                supplier.getTaxCode(), line(invLine, poLine, "0.1000", "0.0800"));
        assertThat(result).hasSize(1);
        assertThat(result.get(0).exceptionType()).isEqualTo(ExceptionType.TAX_RATE_MISMATCH);
        assertThat(result.get(0).status()).isEqualTo(ExceptionStatus.OPEN);

        List<MatchExceptionDto> again = taxCheckApi.checkAndRecord(invoiceId, null, supplier.getId(),
                supplier.getTaxCode(), line(invLine, poLine, "0.1000", "0.0800"));
        assertThat(again).hasSize(1);
        assertThat(again.get(0).id()).isEqualTo(result.get(0).id());
    }

    @Test
    void wrongTaxCodeCreatesOpenTaxCodeException() {
        List<MatchExceptionDto> result = taxCheckApi.checkAndRecord(UUID.randomUUID(), null, supplier.getId(),
                "9999999999", line(UUID.randomUUID(), UUID.randomUUID(), "0.1000", "0.1000"));
        assertThat(result).hasSize(1);
        assertThat(result.get(0).exceptionType()).isEqualTo(ExceptionType.TAX_CODE_MISMATCH);
        assertThat(result.get(0).details()).containsEntry("actual_value", "9999999999");
    }

    @Test
    void wrongTaxCodeAndVatRateTogetherCreateBothOpenExceptions() {
        List<MatchExceptionDto> result = taxCheckApi.checkAndRecord(UUID.randomUUID(), null, supplier.getId(),
                "9999999999", line(UUID.randomUUID(), UUID.randomUUID(), "0.0500", "0.1000"));
        assertThat(result).extracting(MatchExceptionDto::exceptionType)
                .containsExactlyInAnyOrder(ExceptionType.TAX_CODE_MISMATCH, ExceptionType.TAX_RATE_MISMATCH);
    }

    @ParameterizedTest(name = "[{index}] qty={0} price={1} amt={2} grn={3} -> {4}")
    @CsvSource({
            "1.0000,  0.5000,  10000.0000,  true,  true",
            "-1.0000, -0.5000, -10000.0000, true,  true",
            "1.0001,  0.5000,  10000.0000,  true,  false",
            "-1.0001, 0.5000,  10000.0000,  true,  false",
            "1.0000,  0.5001,  10000.0000,  true,  false",
            "1.0000,  0.5000,  10000.0001,  true,  false",
            "1.0000,  0.5000,  -10000.0001, true,  false",
            "0.0000,  0.0000,  0.0000,      false, false",
    })
    void toleranceBoundaryAgainstRealPolicy(String qty, String price, String amt, boolean grn, boolean within) {
        policyRepository.saveAndFlush(TestFixtures.tolerancePolicy()
                .supplier(supplier).itemCategory(category)
                .qtyTolerancePct("1.0000").priceTolerancePct("0.5000").amountToleranceAbs("10000.0000")
                .requireGrn(true).build());
        clearPolicyCache();

        ToleranceEvaluation r = toleranceApi.evaluate(supplier.getId(), category, new BigDecimal("5000000"),
                new BigDecimal(qty), new BigDecimal(price), new BigDecimal(amt), grn);

        assertThat(r.priorityLevel()).isEqualTo(1);
        assertThat(r.withinTolerance()).isEqualTo(within);
    }

    @Test
    void twoWayPolicyAllowsMissingGrn() {
        policyRepository.saveAndFlush(TestFixtures.tolerancePolicy()
                .supplier(supplier).itemCategory(category)
                .qtyTolerancePct("0.0000").priceTolerancePct("1.0000").amountToleranceAbs("5000.0000")
                .requireGrn(false).build());
        clearPolicyCache();

        ToleranceEvaluation r = toleranceApi.evaluate(supplier.getId(), category, new BigDecimal("1000000"),
                BigDecimal.ZERO, new BigDecimal("1.0000"), new BigDecimal("5000.0000"), false);

        assertThat(r.grnRequirementMet()).isTrue();
        assertThat(r.withinTolerance()).isTrue();
    }

    @Test
    void policySelectionFollowsPriorityHierarchy() {
        UUID rangePolicyId = UUID.randomUUID();
        UUID catPolicyId = UUID.randomUUID();
        UUID tempDefaultId = UUID.randomUUID();
        boolean insertedTempDefault = false;
        String globalCategory = "GLB-" + TestFixtures.nextSeq();

        try {
            policyRepository.saveAndFlush(TestFixtures.tolerancePolicy()
                    .supplier(supplier).itemCategory(null)
                    .qtyTolerancePct("2.0000").priceTolerancePct("2.0000").amountToleranceAbs("20000.0000")
                    .requireGrn(true).build());

            jdbcTemplate.update("""
                    INSERT INTO tolerance_policy (id, name, supplier_id, item_category, min_amount, max_amount,
                        qty_tolerance_pct, price_tolerance_pct, amount_tolerance_abs, require_grn, is_default, is_active)
                    VALUES (?, ?, NULL, ?, NULL, NULL, 3.0000, 3.0000, 30000.0000, TRUE, FALSE, TRUE)""",
                    catPolicyId, "Cat-Only-" + globalCategory, globalCategory);

            jdbcTemplate.update("""
                    INSERT INTO tolerance_policy (id, name, supplier_id, item_category, min_amount, max_amount,
                        qty_tolerance_pct, price_tolerance_pct, amount_tolerance_abs, require_grn, is_default, is_active)
                    VALUES (?, ?, NULL, NULL, 7770000000.0000, 7780000000.0000, 4.0000, 4.0000, 40000.0000, TRUE, FALSE, TRUE)""",
                    rangePolicyId, "Range-Only-" + TestFixtures.nextSeq());

            Integer defaultCount = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM tolerance_policy WHERE is_default = TRUE AND is_active = TRUE",
                    Integer.class);
            if (defaultCount == null || defaultCount == 0) {
                jdbcTemplate.update("""
                        INSERT INTO tolerance_policy (id, name, supplier_id, item_category, min_amount, max_amount,
                            qty_tolerance_pct, price_tolerance_pct, amount_tolerance_abs, require_grn, is_default, is_active)
                        VALUES (?, ?, NULL, NULL, NULL, NULL, 1.0000, 1.0000, 10000.0000, TRUE, TRUE, TRUE)""",
                        tempDefaultId, "Temp-Default-" + TestFixtures.nextSeq());
                insertedTempDefault = true;
            }
            clearPolicyCache();

            Supplier otherSupplier = supplierRepository.saveAndFlush(TestFixtures.supplier().build());

            ToleranceEvaluation p2 = toleranceApi.evaluate(supplier.getId(), "OTHER", new BigDecimal("100000"),
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, true);
            assertThat(p2.priorityLevel()).isEqualTo(2);

            ToleranceEvaluation p3Cat = toleranceApi.evaluate(otherSupplier.getId(), globalCategory, new BigDecimal("100000"),
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, true);
            assertThat(p3Cat.priorityLevel()).isEqualTo(3);
            assertThat(p3Cat.policyId()).isEqualTo(catPolicyId);

            ToleranceEvaluation p3Range = toleranceApi.evaluate(otherSupplier.getId(), "OTHER", new BigDecimal("7775000000"),
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, true);
            assertThat(p3Range.priorityLevel()).isEqualTo(3);
            assertThat(p3Range.policyId()).isEqualTo(rangePolicyId);

            ToleranceEvaluation p4 = toleranceApi.evaluate(otherSupplier.getId(), "OTHER", new BigDecimal("100000"),
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, true);
            assertThat(p4.priorityLevel()).isEqualTo(4);
        } finally {
            jdbcTemplate.update("DELETE FROM tolerance_policy WHERE id IN (?, ?)", rangePolicyId, catPolicyId);
            if (insertedTempDefault) {
                jdbcTemplate.update("DELETE FROM tolerance_policy WHERE id = ?", tempDefaultId);
            }
            clearPolicyCache();
        }
    }

    @Test
    void manualMatchEvaluatesToleranceAtBoundaryAndRecordsNoExceptionsWhenClean() {
        TolerancePolicy policy = policyRepository.saveAndFlush(TestFixtures.tolerancePolicy()
                .supplier(supplier).itemCategory(null)
                .qtyTolerancePct("1.0000").priceTolerancePct("0.5000").amountToleranceAbs("5000.0000")
                .requireGrn(true).build());
        clearPolicyCache();

        BigDecimal qty = new BigDecimal("10.0000");
        BigDecimal poPrice = new BigDecimal("100000.0000");
        BigDecimal invPrice = new BigDecimal("100500.0000");

        PurchaseOrder po = new PurchaseOrder("BE2-PO-OK-" + TestFixtures.nextSeq(), supplier.getId(),
                LocalDate.of(2026, 12, 1), com.tmw.backend.purchaseorder.CurrencyCode.VND);
        po.addLine(new PurchaseOrderLine(1, "BE2-ITEM-OK", "Clean item", qty, poPrice, new BigDecimal("0.1000")));
        po = purchaseOrderService.createOrder(po);
        PurchaseOrderLine poLine = po.getLines().get(0);

        GoodsReceipt grn = new GoodsReceipt("BE2-GRN-OK-" + TestFixtures.nextSeq(), po.getId(),
                LocalDate.of(2026, 12, 2), "OK", null);
        grn.addLine(new GoodsReceiptLine(poLine.getId(), qty, null), po.getId());
        grn = goodsReceiptRepository.saveAndFlush(grn);
        capacityAllocationService.addReceived(poLine.getId(), qty, qty.multiply(poPrice).setScale(4, RoundingMode.HALF_UP));

        Invoice invoice = new Invoice(supplier.getId(), po.getId(), "BE2OK",
                "INV-" + TestFixtures.nextSeq(), LocalDate.of(2026, 12, 3), CurrencyCode.VND, null);
        invoice.assignSupplierTaxCode(supplier.getTaxCode());
        invoice.addLine(new InvoiceLine(1, poLine.getId(), "BE2-ITEM-OK", "Clean item", qty, invPrice, new BigDecimal("0.1000")));
        invoice.recalculateTotals();
        invoice = invoiceRepository.saveAndFlush(invoice);
        InvoiceLine invLine = invoice.getLines().get(0);

        MatchProposalResponse response = manualMatchService.createManualMatch(new ManualMatchRequest(
                invoice.getId(),
                List.of(new ManualAllocationLineRequest(invLine.getId(), poLine.getId(), grn.getLines().get(0).getId(), qty, null)),
                true
        ));

        Match saved = matchProposalRepository.findWithLinesById(response.id()).orElseThrow();
        assertThat(saved.getTolerancePolicyId()).isEqualTo(policy.getId());
        assertThat(saved.isHasVarianceException()).isFalse();
        assertThat(saved.getLines().get(0).getWithinTolerance()).isTrue();

        Integer exCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM match_exception WHERE invoice_id = ? AND status = 'OPEN'",
                Integer.class, invoice.getId());
        assertThat(exCount).isZero();
    }

    @Test
    void manualMatchFlagsOutOfToleranceAndRecordsVarianceAndTaxExceptions() {
        TolerancePolicy policy = policyRepository.saveAndFlush(TestFixtures.tolerancePolicy()
                .supplier(supplier).itemCategory(null)
                .qtyTolerancePct("1.0000").priceTolerancePct("0.5000").amountToleranceAbs("5000.0000")
                .requireGrn(true).build());
        clearPolicyCache();

        BigDecimal qty = new BigDecimal("10.0000");
        BigDecimal poPrice = new BigDecimal("100000.0000");
        BigDecimal invPrice = new BigDecimal("105000.0000");

        PurchaseOrder po = new PurchaseOrder("BE2-PO-ERR-" + TestFixtures.nextSeq(), supplier.getId(),
                LocalDate.of(2026, 12, 1), com.tmw.backend.purchaseorder.CurrencyCode.VND);
        po.addLine(new PurchaseOrderLine(1, "BE2-ITEM-ERR", "Variance item", qty, poPrice, new BigDecimal("0.0800")));
        po = purchaseOrderService.createOrder(po);
        PurchaseOrderLine poLine = po.getLines().get(0);

        GoodsReceipt grn = new GoodsReceipt("BE2-GRN-ERR-" + TestFixtures.nextSeq(), po.getId(),
                LocalDate.of(2026, 12, 2), "OK", null);
        grn.addLine(new GoodsReceiptLine(poLine.getId(), qty, null), po.getId());
        grn = goodsReceiptRepository.saveAndFlush(grn);
        capacityAllocationService.addReceived(poLine.getId(), qty, qty.multiply(poPrice).setScale(4, RoundingMode.HALF_UP));

        Invoice invoice = new Invoice(supplier.getId(), po.getId(), "BE2ERR",
                "INV-" + TestFixtures.nextSeq(), LocalDate.of(2026, 12, 3), CurrencyCode.VND, null);
        invoice.assignSupplierTaxCode("9999999999");
        invoice.addLine(new InvoiceLine(1, poLine.getId(), "BE2-ITEM-ERR", "Variance item", qty, invPrice, new BigDecimal("0.1000")));
        invoice.recalculateTotals();
        invoice = invoiceRepository.saveAndFlush(invoice);
        InvoiceLine invLine = invoice.getLines().get(0);

        MatchProposalResponse response = manualMatchService.createManualMatch(new ManualMatchRequest(
                invoice.getId(),
                List.of(new ManualAllocationLineRequest(invLine.getId(), poLine.getId(), grn.getLines().get(0).getId(), qty, null)),
                true
        ));

        Match saved = matchProposalRepository.findWithLinesById(response.id()).orElseThrow();
        assertThat(saved.getTolerancePolicyId()).isEqualTo(policy.getId());
        assertThat(saved.isHasVarianceException()).isTrue();
        assertThat(saved.getLines().get(0).getWithinTolerance()).isFalse();

        List<String> openTypes = jdbcTemplate.queryForList(
                "SELECT exception_type FROM match_exception WHERE invoice_id = ? AND match_id = ? AND status = 'OPEN'",
                String.class, invoice.getId(), saved.getId());
        assertThat(openTypes).containsExactlyInAnyOrder(
                ExceptionType.PRICE_VARIANCE.name(),
                ExceptionType.AMOUNT_VARIANCE.name(),
                ExceptionType.TAX_RATE_MISMATCH.name(),
                ExceptionType.TAX_CODE_MISMATCH.name()
        );
    }

    @Test
    void manualMatchWithoutGrnRecordsMissingGrnWhenPolicyRequiresGrn() {
        TolerancePolicy policy = policyRepository.saveAndFlush(TestFixtures.tolerancePolicy()
                .supplier(supplier).itemCategory(null)
                .qtyTolerancePct("1.0000").priceTolerancePct("1.0000").amountToleranceAbs("10000.0000")
                .requireGrn(true).build());
        clearPolicyCache();

        BigDecimal qty = new BigDecimal("10.0000");
        BigDecimal price = new BigDecimal("100000.0000");

        PurchaseOrder po = new PurchaseOrder("BE2-PO-NOGRN-" + TestFixtures.nextSeq(), supplier.getId(),
                LocalDate.of(2026, 12, 1), com.tmw.backend.purchaseorder.CurrencyCode.VND);
        po.addLine(new PurchaseOrderLine(1, "BE2-ITEM-NG", "No GRN item", qty, price, new BigDecimal("0.1000")));
        po = purchaseOrderService.createOrder(po);
        PurchaseOrderLine poLine = po.getLines().get(0);

        Invoice invoice = new Invoice(supplier.getId(), po.getId(), "BE2NG",
                "INV-" + TestFixtures.nextSeq(), LocalDate.of(2026, 12, 3), CurrencyCode.VND, null);
        invoice.assignSupplierTaxCode(supplier.getTaxCode());
        invoice.addLine(new InvoiceLine(1, poLine.getId(), "BE2-ITEM-NG", "No GRN item", qty, price, new BigDecimal("0.1000")));
        invoice.recalculateTotals();
        invoice = invoiceRepository.saveAndFlush(invoice);
        InvoiceLine invLine = invoice.getLines().get(0);

        MatchProposalResponse response = manualMatchService.createManualMatch(new ManualMatchRequest(
                invoice.getId(),
                List.of(new ManualAllocationLineRequest(invLine.getId(), poLine.getId(), null, qty, null)),
                false
        ));

        Match saved = matchProposalRepository.findWithLinesById(response.id()).orElseThrow();
        assertThat(saved.getTolerancePolicyId()).isEqualTo(policy.getId());
        assertThat(saved.isHasVarianceException()).isTrue();
        assertThat(saved.getLines().get(0).getWithinTolerance()).isFalse();

        List<String> openTypes = jdbcTemplate.queryForList(
                "SELECT exception_type FROM match_exception WHERE invoice_id = ? AND match_id = ? AND status = 'OPEN'",
                String.class, invoice.getId(), saved.getId());
        assertThat(openTypes).containsExactly(ExceptionType.MISSING_GRN.name());
    }
}