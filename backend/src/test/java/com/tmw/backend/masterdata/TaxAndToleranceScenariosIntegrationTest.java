package com.tmw.backend.masterdata;

import com.tmw.backend.masterdata.api.TaxCheckApi;
import com.tmw.backend.masterdata.api.TaxCheckApi.LineVat;
import com.tmw.backend.masterdata.api.ToleranceEvaluation;
import com.tmw.backend.masterdata.api.ToleranceEvaluationApi;
import com.tmw.backend.masterdata.config.PolicyCacheConfig;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.masterdata.repository.TolerancePolicyRepository;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.testinfra.PostgresContainerBase;
import com.tmw.backend.testinfra.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Kịch bản thuế và dung sai chạy trên PostgreSQL thật (Testcontainers) cùng ExceptionFactoryService thật. */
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

    private Supplier supplier;
    private String category;

    @BeforeEach
    void setUp() {
        supplier = supplierRepository.saveAndFlush(TestFixtures.supplier().build());
        category = "CAT-" + TestFixtures.nextSeq();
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
    void wrongVatRateCreatesOpenTaxRateException() {
        UUID invoiceId = UUID.randomUUID();
        UUID invLine = UUID.randomUUID();
        UUID poLine = UUID.randomUUID();
        List<MatchExceptionDto> result = taxCheckApi.checkAndRecord(invoiceId, null, supplier.getId(),
                supplier.getTaxCode(), line(invLine, poLine, "0.1000", "0.0800"));
        assertThat(result).hasSize(1);
        assertThat(result.get(0).exceptionType()).isEqualTo(ExceptionType.TAX_RATE_MISMATCH);
        assertThat(result.get(0).status()).isEqualTo(ExceptionStatus.OPEN);

        // chạy lại cùng dữ liệu: không sinh thêm ngoại lệ OPEN trùng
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

    // Chính sách NCC + nhóm hàng: qty 1%, giá 0.5%, thành tiền 10000, bắt buộc GRN.
    // cột: qtyPct, pricePct, amountVar, grnPresent, kỳ vọng within
    @ParameterizedTest(name = "[{index}] qty={0} price={1} amt={2} grn={3} -> {4}")
    @CsvSource({
            "1.0000, 0.5000, 10000.0000,  true,  true",    // đúng biên
            "1.0001, 0.5000, 10000.0000,  true,  false",   // vượt biên số lượng
            "1.0000, 0.5001, 10000.0000,  true,  false",   // vượt biên giá
            "1.0000, 0.5000, 10000.0001,  true,  false",   // vượt biên thành tiền
            "0.0000, 0.0000, 0.0000,      false, false",   // thiếu GRN
    })
    void toleranceBoundaryAgainstRealPolicy(String qty, String price, String amt, boolean grn, boolean within) {
        policyRepository.saveAndFlush(TestFixtures.tolerancePolicy()
                .supplier(supplier).itemCategory(category)
                .qtyTolerancePct("1.0000").priceTolerancePct("0.5000").amountToleranceAbs("10000.0000")
                .requireGrn(true).build());
        cacheManager.getCache(PolicyCacheConfig.TOLERANCE_POLICIES).clear();

        ToleranceEvaluation r = toleranceApi.evaluate(supplier.getId(), category, new BigDecimal("5000000"),
                new BigDecimal(qty), new BigDecimal(price), new BigDecimal(amt), grn);

        assertThat(r.priorityLevel()).isEqualTo(1);
        assertThat(r.withinTolerance()).isEqualTo(within);
    }
}
