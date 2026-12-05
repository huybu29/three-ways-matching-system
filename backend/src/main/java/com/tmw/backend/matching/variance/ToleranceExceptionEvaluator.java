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
import com.tmw.backend.masterdata.entity.TolerancePolicy;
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
            TolerancePolicy policy
    ) {
        if (input == null || policy == null) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Dữ liệu kiểm tra dung sai và TolerancePolicy không được null"
            );
        }

        List<CreateMatchExceptionCommand> commands = new ArrayList<>();

        if (policy.isRequireGrn() && !input.hasLinkedGrn()) {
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

        BigDecimal qtyVariance = input.invoiceQty().subtract(input.referenceQty()).setScale(4, RoundingMode.HALF_UP);
        BigDecimal qtyVariancePct = calculatePercentageVariance(qtyVariance.abs(), input.referenceQty());
        if (qtyVariancePct.compareTo(policy.getQtyTolerancePct()) > 0) {
            commands.add(new CreateMatchExceptionCommand(
                    input.invoiceId(),
                    input.invoiceLineId(),
                    input.poLineId(),
                    input.matchId(),
                    ExceptionType.QTY_VARIANCE,
                    String.format(
                            "Chênh lệch số lượng (%s%%) vượt ngưỡng cho phép (%s%%)",
                            qtyVariancePct.toPlainString(),
                            policy.getQtyTolerancePct().toPlainString()
                    ),
                    ExceptionDetailsStandard.varianceDetails(
                            "QUANTITY",
                            input.referenceQty(),
                            input.invoiceQty(),
                            qtyVariance,
                            qtyVariancePct,
                            policy.getQtyTolerancePct(),
                            policy.getId()
                    )
            ));
        }

        BigDecimal priceVariance = input.invoiceUnitPrice().subtract(input.poUnitPrice()).setScale(4, RoundingMode.HALF_UP);
        BigDecimal priceVariancePct = calculatePercentageVariance(priceVariance.abs(), input.poUnitPrice());
        if (priceVariancePct.compareTo(policy.getPriceTolerancePct()) > 0) {
            commands.add(new CreateMatchExceptionCommand(
                    input.invoiceId(),
                    input.invoiceLineId(),
                    input.poLineId(),
                    input.matchId(),
                    ExceptionType.PRICE_VARIANCE,
                    String.format(
                            "Chênh lệch đơn giá (%s%%) vượt ngưỡng cho phép (%s%%)",
                            priceVariancePct.toPlainString(),
                            policy.getPriceTolerancePct().toPlainString()
                    ),
                    ExceptionDetailsStandard.varianceDetails(
                            "PRICE",
                            input.poUnitPrice(),
                            input.invoiceUnitPrice(),
                            priceVariance,
                            priceVariancePct,
                            policy.getPriceTolerancePct(),
                            policy.getId()
                    )
            ));
        }

        BigDecimal invoiceAmount = input.invoiceQty().multiply(input.invoiceUnitPrice()).setScale(4, RoundingMode.HALF_UP);
        BigDecimal expectedAmount = input.referenceQty().multiply(input.poUnitPrice()).setScale(4, RoundingMode.HALF_UP);
        BigDecimal amountVariance = invoiceAmount.subtract(expectedAmount).setScale(4, RoundingMode.HALF_UP);
        if (amountVariance.abs().compareTo(policy.getAmountToleranceAbs()) > 0) {
            commands.add(new CreateMatchExceptionCommand(
                    input.invoiceId(),
                    input.invoiceLineId(),
                    input.poLineId(),
                    input.matchId(),
                    ExceptionType.AMOUNT_VARIANCE,
                    String.format(
                            "Chênh lệch thành tiền (%s) vượt ngưỡng cho phép (%s)",
                            amountVariance.abs().toPlainString(),
                            policy.getAmountToleranceAbs().toPlainString()
                    ),
                    ExceptionDetailsStandard.varianceDetails(
                            "AMOUNT",
                            expectedAmount,
                            invoiceAmount,
                            amountVariance,
                            null,
                            policy.getAmountToleranceAbs(),
                            policy.getId()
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