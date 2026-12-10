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
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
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
@RequiredArgsConstructor
public class CapacityAllocationServiceImpl implements CapacityAllocationService {

    private final PoLineCapacityRepository capacityRepository;
    private final ApplicationEventPublisher eventPublisher;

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
    @Transactional
    public List<CapacitySnapshot> reserveBatch(List<AllocationLineRequest> items) {
        if (items == null || items.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Danh sách dòng giữ chỗ không được để trống");
        }
        for (AllocationLineRequest item : items) {
            if (item == null) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Phần tử dòng giữ chỗ không được null");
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
                        "Không tìm thấy dữ liệu hạn mức cho PO line: " + poLineId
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
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "poLineId không được để trống");
        }
    }

    private static BigDecimal normalizePositive(BigDecimal value, String fieldName) {
        if (value == null || value.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Trường " + fieldName + " phải lớn hơn 0");
        }
        return value.setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal normalizeNonNegative(BigDecimal value, String fieldName) {
        if (value == null || value.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Trường " + fieldName + " không được âm");
        }
        return value.setScale(4, RoundingMode.HALF_UP);
    }
}