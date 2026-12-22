package com.tmw.backend.matching.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.invoice.api.InvoiceInfo;
import com.tmw.backend.invoice.api.InvoiceLineInfo;
import com.tmw.backend.masterdata.api.TolerancePolicyInfo;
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
    public static final Set<ExceptionType> DEFAULT_AUTO_MATCH_CLOSABLE_TYPES = Set.of(
        ExceptionType.MISSING_PO,
        ExceptionType.NO_CANDIDATE_PO,
        ExceptionType.MISSING_GRN,
        ExceptionType.CAPACITY_EXCEEDED,
        ExceptionType.QTY_VARIANCE,
        ExceptionType.PRICE_VARIANCE,
        ExceptionType.AMOUNT_VARIANCE
);    
    @Transactional
    public List<MatchExceptionDto> evaluateLineCandidates(
            InvoiceInfo invoice,
            InvoiceLineInfo invoiceLine,
            UUID matchId,
            List<PoLineCandidateResult> candidates,
            TolerancePolicyInfo policy
    ) {
        BigDecimal requiredQty = invoiceLine.unmatchedQty();
        if (requiredQty.signum() <= 0) {
            return List.of();
        }

        if (candidates == null || candidates.isEmpty()) {
            MatchExceptionDto missingPo = exceptionFactoryService.createOrGetOpen(
                    new CreateMatchExceptionCommand(
                            invoice.id(),
                            invoiceLine.id(),
                            null,
                            matchId,
                            ExceptionType.MISSING_PO,
                            String.format(
                                    "Không tìm thấy đơn đặt hàng (PO) phù hợp cho dòng %d (mã hàng: %s)",
                                    invoiceLine.lineNo(),
                                    invoiceLine.itemCode()
                            ),
                            ExceptionDetailsStandard.missingPoDetails(
                                    invoice.supplierId(),
                                    invoice.invoiceSeries() + "-" + invoice.invoiceNumber(),
                                    invoiceLine.itemCode(),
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

        boolean missingGrnRecorded = policy.requireGrn() && totalAvailableGrn.compareTo(requiredQty) < 0;
        if (missingGrnRecorded) {
            MatchExceptionDto missingGrn = exceptionFactoryService.createOrGetOpen(
                    new CreateMatchExceptionCommand(
                            invoice.id(),
                            invoiceLine.id(),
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

        BigDecimal referenceQty = policy.requireGrn()
                ? topCandidate.remainingCapacityQty().min(totalAvailableGrn)
                : topCandidate.remainingCapacityQty();

        if (referenceQty.signum() > 0) {
            List<MatchExceptionDto> toleranceExceptions = toleranceExceptionEvaluator.evaluateAndRecord(
                    new LinePolicyCheckInput(
                            invoice.id(),
                            invoiceLine.id(),
                            topCandidate.poId(),
                            topCandidate.poLineId(),
                            matchId,
                            requiredQty,
                            referenceQty,
                            invoiceLine.unitPrice(),
                            topCandidate.unitPrice(),
                            topCandidate.totalReceivedGrnQty(),
                            totalAvailableGrn,
                            totalAvailableGrn.signum() > 0
                    ),
                    policy,
                    !missingGrnRecorded
            );
            lineExceptions.addAll(toleranceExceptions);
        }

        return List.copyOf(lineExceptions);
    }

    @Transactional
public int finalizeCleanInvoiceMatch(UUID invoiceId, UUID actorId) {
    return finalizeCleanInvoiceMatch(invoiceId, actorId, DEFAULT_AUTO_MATCH_CLOSABLE_TYPES);
}

@Transactional
public int finalizeCleanInvoiceMatch(
        UUID invoiceId,
        UUID actorId,
        Set<ExceptionType> closableTypes
) {
    return exceptionFactoryService.autoCloseOpenExceptions(
            invoiceId,
            actorId,
            "Tự động đóng ngoại lệ sau khi đối chiếu lại thành công",
            closableTypes
    );
}
}