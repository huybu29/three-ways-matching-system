package com.tmw.backend.matching.variance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.masterdata.api.ToleranceEvaluation;
import com.tmw.backend.masterdata.api.TolerancePolicyInfo;
import com.tmw.backend.matchexception.api.CreateMatchExceptionCommand;
import com.tmw.backend.matchexception.api.ExceptionDetailsStandard;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ToleranceExceptionEvaluator {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final ExceptionFactoryService exceptionFactoryService;

    public record LinePolicyCheckInput(
            UUID invoiceId,
            UUID invoiceLineId,
            UUID poId,
            UUID poLineId,
            UUID matchId,
            BigDecimal invoiceQty,
            BigDecimal referenceQty,
            BigDecimal invoiceUnitPrice,
            BigDecimal poUnitPrice,
            BigDecimal receivedGrnQty,
            BigDecimal availableGrnQty,
            boolean hasLinkedGrn
    ) {
    }

    @Transactional
    public List<MatchExceptionDto> evaluateAndRecord(
            LinePolicyCheckInput input,
            TolerancePolicyInfo policy
    ) {
        return evaluateAndRecord(input, policy, true);
    }

    @Transactional
    public List<MatchExceptionDto> evaluateAndRecord(
            LinePolicyCheckInput input,
            TolerancePolicyInfo policy,
            boolean includeMissingGrn
    ) {
        if (input == null || policy == null) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Dữ liệu kiểm tra dung sai và TolerancePolicy không được null"
            );
        }

        BigDecimal qtyVariance = input.invoiceQty().subtract(input.referenceQty()).setScale(4, RoundingMode.HALF_UP);
        BigDecimal qtyVariancePct = calculatePercentageVariance(qtyVariance.abs(), input.referenceQty());
        BigDecimal priceVariance = input.invoiceUnitPrice().subtract(input.poUnitPrice()).setScale(4, RoundingMode.HALF_UP);
        BigDecimal priceVariancePct = calculatePercentageVariance(priceVariance.abs(), input.poUnitPrice());
        BigDecimal invoiceAmount = input.invoiceQty().multiply(input.invoiceUnitPrice()).setScale(4, RoundingMode.HALF_UP);
        BigDecimal expectedAmount = input.referenceQty().multiply(input.poUnitPrice()).setScale(4, RoundingMode.HALF_UP);
        BigDecimal amountVariance = invoiceAmount.subtract(expectedAmount).setScale(4, RoundingMode.HALF_UP);

        boolean grnOk = !policy.requireGrn() || input.hasLinkedGrn();
        boolean qtyOk = qtyVariancePct.compareTo(policy.qtyTolerancePct()) <= 0;
        boolean priceOk = priceVariancePct.compareTo(policy.priceTolerancePct()) <= 0;
        boolean amountOk = amountVariance.abs().compareTo(policy.amountToleranceAbs()) <= 0;

        ToleranceEvaluation evaluation = new ToleranceEvaluation(
                policy.id(),
                null,
                0,
                qtyOk,
                priceOk,
                amountOk,
                grnOk,
                grnOk && qtyOk && priceOk && amountOk
        );

        VarianceResult variance = new VarianceResult(
                input.referenceQty(),
                qtyVariance,
                qtyVariancePct,
                priceVariance,
                priceVariancePct,
                amountVariance
        );

        return recordFromEvaluation(input, variance, evaluation, policy, includeMissingGrn);
    }

    @Transactional
    public List<MatchExceptionDto> recordFromEvaluation(
            LinePolicyCheckInput input,
            VarianceResult variance,
            ToleranceEvaluation evaluation,
            TolerancePolicyInfo policy,
            boolean includeMissingGrn
    ) {
        if (input == null || variance == null || evaluation == null) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Dữ liệu kết quả đánh giá dung sai không được null"
            );
        }

        if (evaluation.withinTolerance()) {
            return List.of();
        }

        UUID policyId = evaluation.policyId() != null ? evaluation.policyId() : (policy != null ? policy.id() : null);
        BigDecimal qtyThreshold = policy != null ? policy.qtyTolerancePct() : evaluation.qtyTolerancePct();
        BigDecimal priceThreshold = policy != null ? policy.priceTolerancePct() : evaluation.priceTolerancePct();
        BigDecimal amountThreshold = policy != null ? policy.amountToleranceAbs() : evaluation.amountToleranceAbs();

        List<CreateMatchExceptionCommand> commands = new ArrayList<>();

        if (includeMissingGrn && !evaluation.grnRequirementMet()) {
            commands.add(new CreateMatchExceptionCommand(
                    input.invoiceId(),
                    input.invoiceLineId(),
                    input.poLineId(),
                    input.matchId(),
                    ExceptionType.MISSING_GRN,
                    "Chính sách dung sai yêu cầu đối chiếu 3 chiều nhưng chưa có phiếu nhập kho (GRN)",
                    ExceptionDetailsStandard.missingGrnDetails(
                            input.poId(),
                            input.poLineId(),
                            input.invoiceQty(),
                            input.receivedGrnQty(),
                            input.availableGrnQty()
                    )
            ));
        }

        if (!evaluation.qtyWithinTolerance()) {
            commands.add(new CreateMatchExceptionCommand(
                    input.invoiceId(),
                    input.invoiceLineId(),
                    input.poLineId(),
                    input.matchId(),
                    ExceptionType.QTY_VARIANCE,
                    String.format(
                            "Chênh lệch số lượng (%s%%) vượt ngưỡng cho phép (%s%%)",
                            variance.qtyVariancePct().toPlainString(),
                            qtyThreshold != null ? qtyThreshold.toPlainString() : "N/A"
                    ),
                    ExceptionDetailsStandard.varianceDetails(
                            "QUANTITY",
                            input.referenceQty(),
                            input.invoiceQty(),
                            variance.qtyVariance(),
                            variance.qtyVariancePct(),
                            qtyThreshold,
                            policyId
                    )
            ));
        }

        if (!evaluation.priceWithinTolerance()) {
            commands.add(new CreateMatchExceptionCommand(
                    input.invoiceId(),
                    input.invoiceLineId(),
                    input.poLineId(),
                    input.matchId(),
                    ExceptionType.PRICE_VARIANCE,
                    String.format(
                            "Chênh lệch đơn giá (%s%%) vượt ngưỡng cho phép (%s%%)",
                            variance.priceVariancePct().toPlainString(),
                            priceThreshold != null ? priceThreshold.toPlainString() : "N/A"
                    ),
                    ExceptionDetailsStandard.varianceDetails(
                            "PRICE",
                            input.poUnitPrice(),
                            input.invoiceUnitPrice(),
                            variance.priceVariance(),
                            variance.priceVariancePct(),
                            priceThreshold,
                            policyId
                    )
            ));
        }

        if (!evaluation.amountWithinTolerance()) {
            BigDecimal invoiceAmount = input.invoiceQty().multiply(input.invoiceUnitPrice()).setScale(4, RoundingMode.HALF_UP);
            BigDecimal expectedAmount = input.referenceQty().multiply(input.poUnitPrice()).setScale(4, RoundingMode.HALF_UP);
            commands.add(new CreateMatchExceptionCommand(
                    input.invoiceId(),
                    input.invoiceLineId(),
                    input.poLineId(),
                    input.matchId(),
                    ExceptionType.AMOUNT_VARIANCE,
                    String.format(
                            "Chênh lệch thành tiền (%s) vượt ngưỡng cho phép (%s)",
                            variance.amountVariance().abs().toPlainString(),
                            amountThreshold != null ? amountThreshold.toPlainString() : "N/A"
                    ),
                    ExceptionDetailsStandard.varianceDetails(
                            "AMOUNT",
                            expectedAmount,
                            invoiceAmount,
                            variance.amountVariance(),
                            null,
                            amountThreshold,
                            policyId
                    )
            ));
        }

        if (commands.isEmpty()) {
            return List.of();
        }
        return exceptionFactoryService.createBatchIdempotent(commands);
    }

    private static BigDecimal calculatePercentageVariance(BigDecimal absDiff, BigDecimal baseline) {
        if (absDiff == null || absDiff.signum() == 0) {
            return ZERO;
        }
        if (baseline == null || baseline.signum() == 0) {
            return HUNDRED.setScale(4, RoundingMode.HALF_UP);
        }
        return absDiff.multiply(HUNDRED).divide(baseline, 4, RoundingMode.HALF_UP);
    }
}