package com.tmw.backend.matching.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.masterdata.entity.TolerancePolicy;
import com.tmw.backend.matchexception.api.CreateMatchExceptionCommand;
import com.tmw.backend.matchexception.api.ExceptionDetailsStandard;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matching.candidate.PoLineCandidateResult;
import com.tmw.backend.matching.variance.ToleranceExceptionEvaluator;
import com.tmw.backend.matching.variance.ToleranceExceptionEvaluator.LinePolicyCheckInput;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MatchingExceptionEvaluator {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

    private final ExceptionFactoryService exceptionFactoryService;
    private final ToleranceExceptionEvaluator toleranceExceptionEvaluator;

    @Transactional
    public List<MatchExceptionDto> evaluateLineCandidates(
            Invoice invoice,
            InvoiceLine invoiceLine,
            UUID matchId,
            List<PoLineCandidateResult> candidates,
            TolerancePolicy policy
    ) {
        BigDecimal requiredQty = invoiceLine.getUnmatchedQty();
        if (requiredQty.signum() <= 0) {
            return List.of();
        }

        if (candidates == null || candidates.isEmpty()) {
            MatchExceptionDto missingPo = exceptionFactoryService.createOrGetOpen(
                    new CreateMatchExceptionCommand(
                            invoice.getId(),
                            invoiceLine.getId(),
                            null,
                            matchId,
                            ExceptionType.MISSING_PO,
                            String.format(
                                    "Không tìm thấy đơn đặt hàng (PO) phù hợp cho dòng %d (mã hàng: %s)",
                                    invoiceLine.getLineNo(),
                                    invoiceLine.getItemCode()
                            ),
                            ExceptionDetailsStandard.missingPoDetails(
                                    invoice.getSupplierId(),
                                    invoice.getInvoiceSeries() + "-" + invoice.getInvoiceNumber(),
                                    invoiceLine.getItemCode(),
                                    requiredQty
                            )
                    )
            );
            return List.of(missingPo);
        }

        PoLineCandidateResult topCandidate = candidates.get(0);
        BigDecimal totalAvailableGrn = candidates.stream()
                .map(PoLineCandidateResult::remainingGrnQty)
                .reduce(ZERO, BigDecimal::add);

        List<MatchExceptionDto> lineExceptions = new ArrayList<>();

        if (policy.isRequireGrn() && totalAvailableGrn.compareTo(requiredQty) < 0) {
            MatchExceptionDto missingGrn = exceptionFactoryService.createOrGetOpen(
                    new CreateMatchExceptionCommand(
                            invoice.getId(),
                            invoiceLine.getId(),
                            topCandidate.poLineId(),
                            matchId,
                            ExceptionType.MISSING_GRN,
                            String.format(
                                    "Số lượng nhập kho khả dụng (%s) không đủ so với số lượng hóa đơn (%s) trên PO %s",
                                    totalAvailableGrn.toPlainString(),
                                    requiredQty.toPlainString(),
                                    topCandidate.poNumber()
                            ),
                            ExceptionDetailsStandard.missingGrnDetails(
                                    topCandidate.poId(),
                                    topCandidate.poLineId(),
                                    requiredQty,
                                    topCandidate.totalReceivedGrnQty(),
                                    totalAvailableGrn
                            )
                    )
            );
            lineExceptions.add(missingGrn);
        }

        BigDecimal referenceQty = policy.isRequireGrn()
                ? topCandidate.remainingCapacityQty().min(totalAvailableGrn)
                : topCandidate.remainingCapacityQty();

        if (referenceQty.signum() > 0) {
            List<MatchExceptionDto> toleranceExceptions = toleranceExceptionEvaluator.evaluateAndRecord(
                    new LinePolicyCheckInput(
                            invoice.getId(),
                            invoiceLine.getId(),
                            topCandidate.poId(),
                            topCandidate.poLineId(),
                            matchId,
                            requiredQty,
                            referenceQty,
                            invoiceLine.getUnitPrice(),
                            topCandidate.unitPrice(),
                            topCandidate.totalReceivedGrnQty(),
                            totalAvailableGrn,
                            totalAvailableGrn.signum() > 0
                    ),
                    policy
            );
            lineExceptions.addAll(toleranceExceptions);
        }

        return List.copyOf(lineExceptions);
    }

    @Transactional
    public int finalizeCleanInvoiceMatch(UUID invoiceId, UUID actorId) {
        return exceptionFactoryService.autoCloseOpenExceptions(
                invoiceId,
                actorId,
                "Tự động đóng ngoại lệ sau khi đối chiếu lại thành công"
        );
    }
}