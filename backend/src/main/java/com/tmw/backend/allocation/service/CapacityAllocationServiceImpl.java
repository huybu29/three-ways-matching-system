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
import java.util.function.Function;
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
        validatePoLineId(poLineId);
        BigDecimal normQty = normalizePositive(qty, "qty");
        BigDecimal normAmount = normalizeNonNegative(amount, "amount");

        PoLineCapacity capacity = getCapacityForUpdateOrThrow(poLineId);
        capacity.reserve(normQty, normAmount, requireGrn);
        PoLineCapacity saved = capacityRepository.saveAndFlush(capacity);

        CapacitySnapshot snapshot = saved.toSnapshot();
        eventPublisher.publishEvent(new PoLineCapacityChanged(poLineId, snapshot));
        return snapshot;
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

        PoLineCapacity capacity = getCapacityForUpdateOrThrow(poLineId);
        capacity.confirm(normQty, normAmount);
        PoLineCapacity saved = capacityRepository.saveAndFlush(capacity);
        int updatedRows = capacityRepository.conditionalConfirm(poLineId, normQty, normAmount);
        PoLineCapacity current = getCapacityOrThrow(poLineId);

        if (updatedRows == 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "So luong hoac gia tri xac nhan vuot qua phan dang giu cho (reserved) cua PO line: " + poLineId
            );
        }

        CapacitySnapshot snapshot = saved.toSnapshot();
        eventPublisher.publishEvent(new PoLineCapacityChanged(poLineId, snapshot));
        return snapshot;
    }

    @Override
    @Transactional
    public CapacitySnapshot release(UUID poLineId, BigDecimal qty, BigDecimal amount) {
        validatePoLineId(poLineId);
        BigDecimal normQty = normalizePositive(qty, "qty");
        BigDecimal normAmount = normalizeNonNegative(amount, "amount");

        PoLineCapacity capacity = getCapacityForUpdateOrThrow(poLineId);
        capacity.release(normQty, normAmount);
        PoLineCapacity saved = capacityRepository.saveAndFlush(capacity);
        int updatedRows = capacityRepository.conditionalRelease(poLineId, normQty, normAmount);
        PoLineCapacity current = getCapacityOrThrow(poLineId);

        if (updatedRows == 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "So luong hoac gia tri giai phong vuot qua phan dang giu cho (reserved) cua PO line: " + poLineId
            );
        }

        CapacitySnapshot snapshot = saved.toSnapshot();
        eventPublisher.publishEvent(new PoLineCapacityChanged(poLineId, snapshot));
        return snapshot;
    }

    @Override
    @Transactional
    public CapacitySnapshot addReceived(UUID poLineId, BigDecimal qty, BigDecimal amount) {
        validatePoLineId(poLineId);
        BigDecimal normQty = normalizePositive(qty, "received_qty");
        BigDecimal normAmount = normalizeNonNegative(amount, "received_amount");

        PoLineCapacity capacity = getCapacityForUpdateOrThrow(poLineId);
        capacity.addReceived(normQty, normAmount);
        PoLineCapacity saved = capacityRepository.saveAndFlush(capacity);

        CapacitySnapshot snapshot = saved.toSnapshot();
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

        // Sắp xếp theo poLineId tăng dần trước khi khóa SELECT ... FOR UPDATE để chống Deadlock
        List<AllocationLineRequest> sortedItems = items.stream()
                .sorted(Comparator.comparing(AllocationLineRequest::poLineId))
                .toList();

        List<UUID> distinctSortedIds = sortedItems.stream()
                .map(AllocationLineRequest::poLineId)
                .distinct()
                .toList();

        Map<UUID, PoLineCapacity> lockedCapacities = capacityRepository
                .findAllByPoLineIdInForUpdate(distinctSortedIds)
                .stream()
                .collect(Collectors.toMap(PoLineCapacity::getPoLineId, Function.identity()));

        for (UUID id : distinctSortedIds) {
            if (!lockedCapacities.containsKey(id)) {
                throw new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy dữ liệu hạn mức cho PO line: " + id
                );
            }
        }

        Map<UUID, CapacitySnapshot> snapshotByLineId = new HashMap<>();
        for (AllocationLineRequest item : sortedItems) {
            BigDecimal normQty = normalizePositive(item.qty(), "qty");
            BigDecimal normAmount = normalizeNonNegative(item.amount(), "amount");

            PoLineCapacity capacity = lockedCapacities.get(item.poLineId());
            capacity.reserve(normQty, normAmount, item.requireGrn());
            PoLineCapacity saved = capacityRepository.saveAndFlush(capacity);

            CapacitySnapshot snapshot = saved.toSnapshot();
            snapshotByLineId.put(item.poLineId(), snapshot);
            eventPublisher.publishEvent(new PoLineCapacityChanged(item.poLineId(), snapshot));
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

    private PoLineCapacity getCapacityForUpdateOrThrow(UUID poLineId) {
        return capacityRepository.findByPoLineIdForUpdate(poLineId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy dữ liệu hạn mức cho PO line: " + poLineId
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