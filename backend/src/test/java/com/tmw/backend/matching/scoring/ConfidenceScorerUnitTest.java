package com.tmw.backend.matching.scoring;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;

class ConfidenceScorerTest {

    @Test
    @DisplayName("ConfidenceScorer: khớp tuyệt đối 5 tiêu chí trả về 1.0000; lệch hoàn toàn nằm trong biên [0, 1]")
    void score_returnsBoundedValueBetweenZeroAndOne() {
        ConfidenceWeightProperties props = new ConfidenceWeightProperties();
        props.validateWeights();
        ConfidenceScorer scorer = new ConfidenceScorer(props);

        UUID poId = UUID.randomUUID();
        UUID poLineId = UUID.randomUUID();
        UUID supplierId = UUID.randomUUID();

        ConfidenceBreakdown exact = scorer.score(new ConfidenceInput(
                poId, poLineId, poId, poLineId,
                supplierId, supplierId,
                "ITEM-001", "item-001",
                BigDecimal.ZERO, new BigDecimal("2.0000"),
                BigDecimal.ZERO, new BigDecimal("5.0000")
        ));
        assertThat(exact.overallScore()).isEqualByComparingTo("1.0000");

        ConfidenceBreakdown mismatch = scorer.score(new ConfidenceInput(
                UUID.randomUUID(), null, poId, poLineId,
                UUID.randomUUID(), supplierId,
                "ABC", "XYZ",
                new BigDecimal("100.0000"), new BigDecimal("2.0000"),
                new BigDecimal("100.0000"), new BigDecimal("5.0000")
        ));
        assertThat(mismatch.overallScore()).isEqualByComparingTo("0.0000");
    }

    @Test
    @DisplayName("ConfidenceScorer: thay đổi trọng số cấu hình làm thay đổi tương ứng điểm tổng hợp")
    void score_respectsConfigurableWeights() {
        ConfidenceWeightProperties customProps = new ConfidenceWeightProperties();
        customProps.setPoReference(new BigDecimal("0.1000"));
        customProps.setSupplier(new BigDecimal("0.1000"));
        customProps.setItemCode(new BigDecimal("0.1000"));
        customProps.setPrice(new BigDecimal("0.6000"));
        customProps.setQuantity(new BigDecimal("0.1000"));
        customProps.validateWeights();

        ConfidenceScorer scorer = new ConfidenceScorer(customProps);
        UUID supplierId = UUID.randomUUID();

        // Khớp PO ref, supplier, item_code, qty nhưng lệch giá 100% (priceScore = 0)
        ConfidenceBreakdown result = scorer.score(new ConfidenceInput(
                null, null, UUID.randomUUID(), UUID.randomUUID(),
                supplierId, supplierId,
                "ITEM-A", "ITEM-A",
                new BigDecimal("100.0000"), new BigDecimal("2.0000"),
                BigDecimal.ZERO, new BigDecimal("5.0000")
        ));

        // 0.5*0.1 + 1.0*0.1 + 1.0*0.1 + 0.0*0.6 + 1.0*0.1 = 0.3500
        assertThat(result.overallScore()).isEqualByComparingTo("0.3500");
    }

    @Test
    @DisplayName("ConfidenceWeightProperties: từ chối cấu hình khi tổng trọng số khác 1.0000")
    void validateWeights_throwsWhenSumNotEqualToOne() {
        ConfidenceWeightProperties invalidProps = new ConfidenceWeightProperties();
        invalidProps.setPrice(new BigDecimal("0.5000"));

        assertThatThrownBy(invalidProps::validateWeights)
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }
}