package com.tmw.backend.allocation.service;

import com.tmw.backend.allocation.api.AllocationCapacityExceededException;
import com.tmw.backend.allocation.api.AllocationLineRequest;
import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.allocation.api.CapacitySnapshot;
import com.tmw.backend.allocation.api.PoLineCapacityChanged;
import com.tmw.backend.allocation.repository.PoLineCapacityRepository;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.purchaseorder.entity.PoLineCapacity;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PessimisticLockException;
import org.springframework.beans.factory.annotation.Autowired;
import com.tmw.backend.allocation.api.PoLineCapacity;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class CapacityAllocationServiceImpl implements CapacityAllocationService {

    public static final String METRIC_CAPACITY_CONFLICT = "tmw.allocation.capacity.conflict.total";
    public static final String METRIC_LOCK_WAIT = "tmw.allocation.lock.wait.total";
    public static final String METRIC_RESERVE_DURATION = "tmw.allocation.reserve.duration";

    private final PoLineCapacityRepository capacityRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final Counter capacityConflictCounter;
    private final Counter lockWaitCounter;
    private final Timer reserveDurationTimer;

    public CapacityAllocationServiceImpl(
            PoLineCapacityRepository capacityRepository,
            ApplicationEventPublisher eventPublisher
    ) {
        this(capacityRepository, eventPublisher, new SimpleMeterRegistry());
    }

    @Autowired
    public CapacityAllocationServiceImpl(
            PoLineCapacityRepository capacityRepository,
            ApplicationEventPublisher eventPublisher,
            MeterRegistry meterRegistry
    ) {
        this.capacityRepository = capacityRepository;
        this.eventPublisher = eventPublisher;
        MeterRegistry registry = (meterRegistry != null) ? meterRegistry : new SimpleMeterRegistry();
        this.capacityConflictCounter = Counter.builder(METRIC_CAPACITY_CONFLICT)
                .description("Tong so lan xung dot vuot han muc phan bo PO line")
                .register(registry);
        this.lockWaitCounter = Counter.builder(METRIC_LOCK_WAIT)
                .description("Tong so lan giao dich gap tranh chap hoac timeout cho khoa DB")
                .register(registry);
        this.reserveDurationTimer = Timer.builder(METRIC_RESERVE_DURATION)
                .description("Thoi gian xu ly giu cho han muc (reserve)")
                .register(registry);
    }

    @Override
    @Transactional
    public CapacitySnapshot reserve(UUID poLineId, BigDecimal qty, BigDecimal amount) {
        return reserve(poLineId, qty, amount, false);
    }

    @Override
    @Transactional
    public CapacitySnapshot reserve(UUID poLineId, BigDecimal qty, BigDecimal amount, boolean requireGrn) {
        Timer.Sample sample = Timer.start();
        try {
            validatePoLineId(poLineId);
            BigDecimal normQty = normalizePositive(qty, "qty");
            BigDecimal normAmount = normalizeNonNegative(amount, "amount");

            int updatedRows = capacityRepository.conditionalReserve(poLineId, normQty, normAmount, requireGrn);
            PoLineCapacity current = getCapacityOrThrow(poLineId);

            if (updatedRows == 0) {
                capacityConflictCounter.increment();
                throw new AllocationCapacityExceededException(current.toSnapshot(), normQty, normAmount);
            }

            CapacitySnapshot snapshot = current.toSnapshot();
            eventPublisher.publishEvent(new PoLineCapacityChanged(poLineId, snapshot));
            return snapshot;
        } catch (PessimisticLockingFailureException | PessimisticLockException | LockTimeoutException ex) {
            lockWaitCounter.increment();
            throw ex;
        } finally {
            sample.stop(reserveDurationTimer);
        }
    }

    @Override
    @Transactional
    public CapacitySnapshot confirm(UUID poLineId, BigDecimal qty, BigDecimal amount) {
        validatePoLineId(poLineId);
        BigDecimal normQty = normalizePositive(qty, "qty");
        BigDecimal normAmount = normalizeNonNegative(amount, "amount");

        int updatedRows = capacityRepository.conditionalConfirm(poLineId, normQty, normAmount);
        PoLineCapacity current = getCapacityOrThrow(poLineId);

        if (updatedRows == 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "So luong hoac gia tri xac nhan vuot qua phan dang giu cho (reserved) cua PO line: " + poLineId
            );
        }

        CapacitySnapshot snapshot = current.toSnapshot();
        eventPublisher.publishEvent(new PoLineCapacityChanged(poLineId, snapshot));
        return snapshot;
    }

    @Override
    @Transactional
    public CapacitySnapshot release(UUID poLineId, BigDecimal qty, BigDecimal amount) {
        validatePoLineId(poLineId);
        BigDecimal normQty = normalizePositive(qty, "qty");
        BigDecimal normAmount = normalizeNonNegative(amount, "amount");

        int updatedRows = capacityRepository.conditionalRelease(poLineId, normQty, normAmount);
        PoLineCapacity current = getCapacityOrThrow(poLineId);

        if (updatedRows == 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "So luong hoac gia tri giai phong vuot qua phan dang giu cho (reserved) cua PO line: " + poLineId
            );
        }

        CapacitySnapshot snapshot = current.toSnapshot();
        eventPublisher.publishEvent(new PoLineCapacityChanged(poLineId, snapshot));
        return snapshot;
    }

    @Override
    @Transactional
    public CapacitySnapshot addReceived(UUID poLineId, BigDecimal qty, BigDecimal amount) {
        validatePoLineId(poLineId);
        BigDecimal normQty = normalizePositive(qty, "received_qty");
        BigDecimal normAmount = normalizeNonNegative(amount, "received_amount");

        int updatedRows = capacityRepository.conditionalAddReceived(poLineId, normQty, normAmount);
        PoLineCapacity current = getCapacityOrThrow(poLineId);

        if (updatedRows == 0) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND,
                    "Khong tim thay du lieu han muc cho PO line: " + poLineId
            );
        }

        CapacitySnapshot snapshot = current.toSnapshot();
        eventPublisher.publishEvent(new PoLineCapacityChanged(poLineId, snapshot));
        return snapshot;
    }

    @Override
    @Transactional(readOnly = true)
    public CapacitySnapshot getSnapshot(UUID poLineId) {
        validatePoLineId(poLineId);
        return getCapacityOrThrow(poLineId).toSnapshot();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, CapacitySnapshot> getSnapshots(List<UUID> poLineIds) {
        if (poLineIds == null || poLineIds.isEmpty()) {
            return Map.of();
        }
        return capacityRepository.findAllByPoLineIdIn(poLineIds).stream()
                .collect(Collectors.toMap(
                        PoLineCapacity::getPoLineId,
                        PoLineCapacity::toSnapshot
                ));
    }

    @Override
    @Transactional
    public List<CapacitySnapshot> reserveBatch(List<AllocationLineRequest> items) {
        if (items == null || items.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Danh sach dong giu cho khong duoc de trong");
        }
        for (AllocationLineRequest item : items) {
            if (item == null) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Phan tu dong giu cho khong duoc null");
            }
            validatePoLineId(item.poLineId());
        }

        List<AllocationLineRequest> sortedItems = items.stream()
                .sorted(Comparator.comparing(AllocationLineRequest::poLineId))
                .toList();

        Map<UUID, CapacitySnapshot> snapshotByLineId = new HashMap<>();
        for (AllocationLineRequest item : sortedItems) {
            CapacitySnapshot updated = reserve(item.poLineId(), item.qty(), item.amount(), item.requireGrn());
            snapshotByLineId.put(item.poLineId(), updated);
        }

        List<CapacitySnapshot> orderedResults = new ArrayList<>(items.size());
        for (AllocationLineRequest original : items) {
            orderedResults.add(snapshotByLineId.get(original.poLineId()));
        }
        return orderedResults;
    }

    private PoLineCapacity getCapacityOrThrow(UUID poLineId) {
        return capacityRepository.findByPoLineId(poLineId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Khong tim thay du lieu han muc cho PO line: " + poLineId
                ));
    }

    private static void validatePoLineId(UUID poLineId) {
        if (poLineId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "poLineId khong duoc de trong");
        }
    }

    private static BigDecimal normalizePositive(BigDecimal value, String fieldName) {
        if (value == null || value.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Truong " + fieldName + " phai lon hon 0");
        }
        return value.setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal normalizeNonNegative(BigDecimal value, String fieldName) {
        if (value == null || value.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Truong " + fieldName + " khong duoc am");
        }
        return value.setScale(4, RoundingMode.HALF_UP);
    }
}