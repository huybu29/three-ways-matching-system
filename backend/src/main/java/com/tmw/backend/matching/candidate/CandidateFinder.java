package com.tmw.backend.matching.candidate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.matching.candidate.PoCandidateQueryRepository.ConsumedQtyProjection;
import com.tmw.backend.matching.candidate.PoCandidateQueryRepository.GrnLineProjection;
import com.tmw.backend.matching.candidate.PoCandidateQueryRepository.PoLineProjection;
import com.tmw.backend.matching.scoring.ConfidenceBreakdown;
import com.tmw.backend.matching.scoring.ConfidenceInput;
import com.tmw.backend.matching.scoring.ConfidenceScorer;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CandidateFinder {

    private static final BigDecimal ZERO_QTY = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final UUID NON_MATCHING_PO_SENTINEL = UUID.fromString("00000000-0000-0000-0000-000000000000");

    private static final java.time.LocalDate MIN_ORDER_DATE = java.time.LocalDate.of(1900, 1, 1);
    private static final java.time.LocalDate MAX_ORDER_DATE = java.time.LocalDate.of(9999, 12, 31);

    private final PoCandidateQueryRepository queryRepository;
    private final ConfidenceScorer confidenceScorer;

    @Transactional(readOnly = true)
    public List<PoLineCandidateResult> findCandidates(CandidateSearchCriteria criteria) {
        if (criteria == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "CandidateSearchCriteria không được null");
        }
        if (criteria.orderDateFrom() != null
                && criteria.orderDateTo() != null
                && criteria.orderDateFrom().isAfter(criteria.orderDateTo())) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "orderDateFrom phải nhỏ hơn hoặc bằng orderDateTo"
            );
        }

        String normalizedPoNumber = normalizeUpper(criteria.poNumberReference());
        String normalizedItemCode = normalizeUpper(criteria.itemCode());

        int limit = criteria.normalizedMaxResults();
        // Lấy dư một phần để lọc requireGrn và xếp hạng lại theo ConfidenceScorer
        int fetchSize = Math.min(limit * 3, 300);

        List<PoLineProjection> rawRows = queryRepository.searchOpenCandidates(
                criteria.poIdReference(),
                normalizedPoNumber,
                criteria.invoiceLinePoLineIdHint(),
                criteria.supplierId(),
                normalizedItemCode,
                // Không truyền null cho ngày: PostgreSQL không suy ra được kiểu của "? IS NULL" với tham số
                // ngày (lỗi "could not determine data type of parameter"), nên thay null bằng biên rộng.
                criteria.orderDateFrom() != null ? criteria.orderDateFrom() : MIN_ORDER_DATE,
                criteria.orderDateTo() != null ? criteria.orderDateTo() : MAX_ORDER_DATE,
                PageRequest.of(0, fetchSize)
        );

        if (rawRows.isEmpty()) {
            return List.of();
        }

        List<UUID> poLineIds = rawRows.stream()
                .map(PoLineProjection::poLineId)
                .distinct()
                .toList();

        // Batch lấy toàn bộ dòng GRN theo danh sách poLineId (sắp xếp FIFO theo received_date ASC)
        List<GrnLineProjection> grnProjections = queryRepository.findGrnLinesByPoLineIds(poLineIds);

        List<UUID> grnLineIds = grnProjections.stream()
                .map(GrnLineProjection::grnLineId)
                .distinct()
                .toList();

        Map<UUID, BigDecimal> consumedByGrnLineId = grnLineIds.isEmpty()
                ? Map.of()
                : queryRepository.sumActiveConsumedQtyByGrnLineIds(grnLineIds).stream()
                .collect(Collectors.toMap(
                        ConsumedQtyProjection::targetId,
                        ConsumedQtyProjection::consumedQty
                ));

        Map<UUID, BigDecimal> unlinkedConsumedByPoLineId = queryRepository.sumUnlinkedActiveQtyByPoLineIds(poLineIds)
                .stream()
                .collect(Collectors.toMap(
                        ConsumedQtyProjection::targetId,
                        ConsumedQtyProjection::consumedQty
                ));

        Map<UUID, List<GrnLineAvailability>> grnAvailabilityByPoLineId = new HashMap<>();
        for (GrnLineProjection g : grnProjections) {
            BigDecimal consumed = consumedByGrnLineId.getOrDefault(g.grnLineId(), ZERO_QTY)
                    .setScale(4, RoundingMode.HALF_UP);
            BigDecimal remaining = g.receivedQty().subtract(consumed).max(ZERO_QTY)
                    .setScale(4, RoundingMode.HALF_UP);

            GrnLineAvailability avail = new GrnLineAvailability(
                    g.grnId(),
                    g.grnNumber(),
                    g.grnLineId(),
                    g.receivedDate(),
                    g.receivedQty().setScale(4, RoundingMode.HALF_UP),
                    consumed,
                    remaining
            );
            grnAvailabilityByPoLineId
                    .computeIfAbsent(g.poLineId(), k -> new ArrayList<>())
                    .add(avail);
        }

        List<PoLineCandidateResult> scoredCandidates = new ArrayList<>(rawRows.size());
        for (PoLineProjection row : rawRows) {
            List<GrnLineAvailability> grnList = grnAvailabilityByPoLineId.getOrDefault(row.poLineId(), List.of());

            BigDecimal sumGrnRemaining = grnList.stream()
                    .map(GrnLineAvailability::remainingQty)
                    .reduce(ZERO_QTY, BigDecimal::add);

            // Trừ thêm phần đã match trên PO line nhưng chưa gắn grn_line_id cụ thể (nếu có)
            BigDecimal unlinkedConsumed = unlinkedConsumedByPoLineId.getOrDefault(row.poLineId(), ZERO_QTY);
            BigDecimal effectiveRemainingGrnQty = sumGrnRemaining.subtract(unlinkedConsumed)
                    .max(ZERO_QTY)
                    .setScale(4, RoundingMode.HALF_UP);

            if (criteria.requireGrn() && effectiveRemainingGrnQty.signum() <= 0) {
                continue;
            }

            BigDecimal priceVarPct = computePriceVariancePct(criteria.invoiceUnitPrice(), row.unitPrice());
            BigDecimal availableForQtyCompare = criteria.requireGrn()
                    ? row.remainingCapacityQty().min(effectiveRemainingGrnQty)
                    : row.remainingCapacityQty();
            BigDecimal qtyVarPct = computeQtyVariancePct(criteria.requestedQty(), availableForQtyCompare);

            UUID effectivePoIdRef = resolveEffectivePoIdReference(criteria, normalizedPoNumber, row);

            ConfidenceBreakdown breakdown = confidenceScorer.score(new ConfidenceInput(
                    effectivePoIdRef,
                    criteria.invoiceLinePoLineIdHint(),
                    row.poId(),
                    row.poLineId(),
                    criteria.supplierId(),
                    row.supplierId(),
                    normalizedItemCode,
                    row.itemCode(),
                    priceVarPct,
                    criteria.effectivePriceTolerancePct(),
                    qtyVarPct,
                    criteria.effectiveQtyTolerancePct()
            ));

            scoredCandidates.add(new PoLineCandidateResult(
                    row.poId(),
                    row.poNumber(),
                    row.orderDate(),
                    row.poStatus(),
                    row.supplierId(),
                    row.poLineId(),
                    row.lineNo(),
                    row.itemCode(),
                    row.description(),
                    row.orderedQty().setScale(4, RoundingMode.HALF_UP),
                    row.unitPrice().setScale(4, RoundingMode.HALF_UP),
                    row.remainingCapacityQty().setScale(4, RoundingMode.HALF_UP),
                    row.remainingCapacityAmount().setScale(4, RoundingMode.HALF_UP),
                    row.totalReceivedGrnQty().setScale(4, RoundingMode.HALF_UP),
                    effectiveRemainingGrnQty,
                    List.copyOf(grnList),
                    breakdown
            ));
        }

        // Xếp hạng ứng viên: Điểm tin cậy DESC -> Có sẵn GRN DESC -> Ngày PO cũ nhất ASC (FIFO)
        scoredCandidates.sort(
                Comparator.comparing((PoLineCandidateResult c) -> c.confidence().overallScore()).reversed()
                        .thenComparing(c -> c.remainingGrnQty().signum() > 0, Comparator.reverseOrder())
                        .thenComparing(PoLineCandidateResult::orderDate)
                        .thenComparing(PoLineCandidateResult::poNumber)
                        .thenComparingInt(PoLineCandidateResult::lineNo)
        );

        return scoredCandidates.size() > limit
                ? List.copyOf(scoredCandidates.subList(0, limit))
                : List.copyOf(scoredCandidates);
    }

    private static UUID resolveEffectivePoIdReference(
            CandidateSearchCriteria criteria,
            String normalizedPoNumber,
            PoLineProjection row
    ) {
        if (criteria.poIdReference() != null) {
            return criteria.poIdReference();
        }
        if (normalizedPoNumber != null) {
            return normalizedPoNumber.equalsIgnoreCase(row.poNumber())
                    ? row.poId()
                    : NON_MATCHING_PO_SENTINEL;
        }
        return null;
    }

    private static BigDecimal computePriceVariancePct(BigDecimal invoiceUnitPrice, BigDecimal poUnitPrice) {
        if (invoiceUnitPrice == null || poUnitPrice == null) {
            return BigDecimal.ZERO;
        }
        if (poUnitPrice.signum() == 0) {
            return invoiceUnitPrice.signum() == 0 ? BigDecimal.ZERO : HUNDRED;
        }
        return invoiceUnitPrice.subtract(poUnitPrice)
                .abs()
                .multiply(HUNDRED)
                .divide(poUnitPrice, 4, RoundingMode.HALF_UP);
    }

    private static BigDecimal computeQtyVariancePct(BigDecimal requestedQty, BigDecimal availableQty) {
        if (requestedQty == null || availableQty == null || requestedQty.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        // Nếu lượng khả dụng >= lượng yêu cầu trên dòng hóa đơn -> không thiếu hụt (0% lệch)
        if (availableQty.compareTo(requestedQty) >= 0) {
            return BigDecimal.ZERO;
        }
        return requestedQty.subtract(availableQty)
                .multiply(HUNDRED)
                .divide(requestedQty, 4, RoundingMode.HALF_UP);
    }

    private static String normalizeUpper(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }
}