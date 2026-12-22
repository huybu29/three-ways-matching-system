package com.tmw.backend.allocation.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.allocation.api.CapacityDrift;
import com.tmw.backend.allocation.api.CapacityDriftDetected;
import com.tmw.backend.allocation.api.PoLineCapacity;
import com.tmw.backend.allocation.api.ReconciliationReport;
import com.tmw.backend.allocation.repository.PoLineCapacityRepository;
import com.tmw.backend.matching.api.MatchLineAllocationGateway;
import com.tmw.backend.matching.api.MatchLineAllocationGateway.PoLineMatchLineTotals;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class CapacityReconciliationService {

    public static final String METRIC_RUNS = "tmw.allocation.reconciliation.runs.total";
    public static final String METRIC_DRIFT_TOTAL = "tmw.allocation.reconciliation.drift.total";
    public static final String METRIC_LAST_DRIFT_COUNT = "tmw.allocation.reconciliation.last_drift_count";

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

    private final PoLineCapacityRepository capacityRepository;
    private final MatchLineAllocationGateway matchLineAllocationGateway;
    private final ApplicationEventPublisher eventPublisher;
    private final Counter runsCounter;
    private final Counter driftCounter;
    private final AtomicInteger lastDriftCount = new AtomicInteger(0);

    public CapacityReconciliationService(
            PoLineCapacityRepository capacityRepository,
            MatchLineAllocationGateway matchLineAllocationGateway,
            ApplicationEventPublisher eventPublisher,
            MeterRegistry meterRegistry
    ) {
        this.capacityRepository = capacityRepository;
        this.matchLineAllocationGateway = matchLineAllocationGateway;
        this.eventPublisher = eventPublisher;
        this.runsCounter = Counter.builder(METRIC_RUNS)
                .description("Tong so lan chay doi soat han muc PO line")
                .register(meterRegistry);
        this.driftCounter = Counter.builder(METRIC_DRIFT_TOTAL)
                .description("Tong so PO line phat hien lech giua match_line va po_line_capacity")
                .register(meterRegistry);
        Gauge.builder(METRIC_LAST_DRIFT_COUNT, lastDriftCount, AtomicInteger::get)
                .description("So luong PO line lech han muc o lan doi soat gan nhat")
                .register(meterRegistry);
    }

    /**
     * Chạy dưới REPEATABLE_READ để cả 2 truy vấn match_line và po_line_capacity đọc cùng 1 snapshot MVCC,
     * tránh cảnh báo giả khi có giao dịch đang commit song song và không chặn các luồng ghi.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReconciliationReport reconcileNow() {
        runsCounter.increment();

        List<PoLineMatchLineTotals> activeTotals = matchLineAllocationGateway.aggregateActiveTotalsByPoLine();
        Map<UUID, PoLineMatchLineTotals> matchTotalsByLineId = activeTotals.stream()
                .collect(Collectors.toMap(PoLineMatchLineTotals::poLineId, Function.identity()));

        List<PoLineCapacity> capacities = matchTotalsByLineId.isEmpty()
                ? capacityRepository.findAllWithNonZeroUsage()
                : capacityRepository.findAllForReconciliation(matchTotalsByLineId.keySet());

        Map<UUID, PoLineCapacity> capacityByLineId = capacities.stream()
                .collect(Collectors.toMap(PoLineCapacity::getPoLineId, Function.identity()));

        Set<UUID> allPoLineIds = new TreeSet<>(Comparator.comparing(UUID::toString));
        allPoLineIds.addAll(matchTotalsByLineId.keySet());
        allPoLineIds.addAll(capacityByLineId.keySet());

        List<CapacityDrift> drifts = new ArrayList<>();
        for (UUID poLineId : allPoLineIds) {
            PoLineCapacity cap = capacityByLineId.get(poLineId);
            PoLineMatchLineTotals mt = matchTotalsByLineId.get(poLineId);

            BigDecimal capResQty = (cap != null) ? cap.getReservedQty() : ZERO;
            BigDecimal capResAmt = (cap != null) ? cap.getReservedAmount() : ZERO;
            BigDecimal capAllocQty = (cap != null) ? cap.getAllocatedQty() : ZERO;
            BigDecimal capAllocAmt = (cap != null) ? cap.getAllocatedAmount() : ZERO;

            BigDecimal mlResQty = (mt != null) ? mt.reservedQty() : ZERO;
            BigDecimal mlResAmt = (mt != null) ? mt.reservedAmount() : ZERO;
            BigDecimal mlAllocQty = (mt != null) ? mt.allocatedQty() : ZERO;
            BigDecimal mlAllocAmt = (mt != null) ? mt.allocatedAmount() : ZERO;

            boolean mismatch = cap == null
                    || capResQty.compareTo(mlResQty) != 0
                    || capResAmt.compareTo(mlResAmt) != 0
                    || capAllocQty.compareTo(mlAllocQty) != 0
                    || capAllocAmt.compareTo(mlAllocAmt) != 0;

            boolean invariantViolated = cap != null && isInvariantViolated(cap);

            if (mismatch || invariantViolated) {
                String summary = buildSummary(cap == null, mismatch, invariantViolated,
                        capResQty, mlResQty, capAllocQty, mlAllocQty,
                        capResAmt, mlResAmt, capAllocAmt, mlAllocAmt);
                CapacityDrift drift = new CapacityDrift(
                        poLineId,
                        capResQty, mlResQty,
                        capResAmt, mlResAmt,
                        capAllocQty, mlAllocQty,
                        capAllocAmt, mlAllocAmt,
                        invariantViolated,
                        summary
                );
                drifts.add(drift);
                log.warn("[CAPACITY-DRIFT] po_line_id={} | {}", poLineId, summary);
            }
        }

        lastDriftCount.set(drifts.size());
        if (!drifts.isEmpty()) {
            driftCounter.increment(drifts.size());
            log.error("[CAPACITY-RECONCILIATION] Phát hiện {}/{} PO line lệch hạn mức",
                    drifts.size(), allPoLineIds.size());
        } else {
            log.info("[CAPACITY-RECONCILIATION] Đối soát khớp 100% ({} PO line kiểm tra)", allPoLineIds.size());
        }

        ReconciliationReport report = new ReconciliationReport(Instant.now(), allPoLineIds.size(), drifts);
        if (report.hasDrift()) {
            eventPublisher.publishEvent(new CapacityDriftDetected(report));
        }
        return report;
    }

    private static boolean isInvariantViolated(PoLineCapacity cap) {
        return cap.getAllocatedQty().compareTo(ZERO) < 0
                || cap.getReservedQty().compareTo(ZERO) < 0
                || cap.getAllocatedAmount().compareTo(ZERO) < 0
                || cap.getReservedAmount().compareTo(ZERO) < 0
                || cap.getAllocatedQty().add(cap.getReservedQty()).compareTo(cap.getOrderedQty()) > 0
                || cap.getAllocatedAmount().add(cap.getReservedAmount()).compareTo(cap.getOrderedAmount()) > 0;
    }

    private static String buildSummary(
            boolean missingCapacityRow,
            boolean mismatch,
            boolean invariantViolated,
            BigDecimal capResQty, BigDecimal mlResQty,
            BigDecimal capAllocQty, BigDecimal mlAllocQty,
            BigDecimal capResAmt, BigDecimal mlResAmt,
            BigDecimal capAllocAmt, BigDecimal mlAllocAmt
    ) {
        if (missingCapacityRow) {
            return String.format(
                    "Thiếu bản ghi po_line_capacity trong khi match_line có reserved_qty=%s, allocated_qty=%s",
                    mlResQty.toPlainString(), mlAllocQty.toPlainString()
            );
        }
        return String.format(
                "mismatch=%s, invariantViolated=%s | reserved_qty(cap=%s, ml=%s) | allocated_qty(cap=%s, ml=%s) | reserved_amt(cap=%s, ml=%s) | allocated_amt(cap=%s, ml=%s)",
                mismatch, invariantViolated,
                capResQty.toPlainString(), mlResQty.toPlainString(),
                capAllocQty.toPlainString(), mlAllocQty.toPlainString(),
                capResAmt.toPlainString(), mlResAmt.toPlainString(),
                capAllocAmt.toPlainString(), mlAllocAmt.toPlainString()
        );
    }
}