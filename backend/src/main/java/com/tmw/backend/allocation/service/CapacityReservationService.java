package com.tmw.backend.allocation.service;

import com.tmw.backend.allocation.api.AllocationLineRequest;
import com.tmw.backend.allocation.api.CapacityReservationApi;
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
import java.util.stream.IntStream;

/**
 * Cài đặt {@link CapacityReservationApi}. Kiểm tra hạn mức TRƯỚC khi gọi {@code PoLineCapacity.reserve},
 * trên dòng đã khóa, nên {@code reserve} không bao giờ ném AllocationCapacityExceededException ở đây.
 * Điều kiện khớp đúng PoLineCapacity.reserve: remainingQty/remainingAmount (vế PO) và
 * allocated + reserved + qty &lt;= received khi requireGrn (vế GRN).
 */
@Service
@RequiredArgsConstructor
public class CapacityReservationService implements CapacityReservationApi {

    private static final int SCALE = 4;

    private final PoLineCapacityRepository capacityRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    @Transactional
    public List<ReservationOutcome> tryReserveBatch(List<AllocationLineRequest> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        for (AllocationLineRequest item : items) {
            if (item == null || item.poLineId() == null) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "poLineId trong yêu cầu giữ chỗ không được để trống");
            }
            requirePositive(item.qty(), "qty");
            requireNonNegative(item.amount(), "amount");
        }

        // Xử lý theo po_line_id tăng dần (cùng thứ tự khóa với reserveBatch của BE-3) để tránh deadlock
        List<Integer> order = IntStream.range(0, items.size()).boxed()
                .sorted(Comparator.comparing((Integer i) -> items.get(i).poLineId()).thenComparing(i -> i))
                .toList();
        List<UUID> distinctSortedIds = order.stream().map(i -> items.get(i).poLineId()).distinct().toList();

        Map<UUID, PoLineCapacity> locked = capacityRepository.findAllByPoLineIdInForUpdate(distinctSortedIds)
                .stream()
                .collect(Collectors.toMap(PoLineCapacity::getPoLineId, Function.identity()));
        for (UUID id : distinctSortedIds) {
            if (!locked.containsKey(id)) {
                throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Không tìm thấy dữ liệu hạn mức cho PO line: " + id);
            }
        }

        ReservationOutcome[] outcomes = new ReservationOutcome[items.size()];
        Map<UUID, Boolean> changed = new HashMap<>();
        for (int index : order) {
            AllocationLineRequest item = items.get(index);
            PoLineCapacity capacity = locked.get(item.poLineId());
            BigDecimal qty = item.qty().setScale(SCALE, RoundingMode.HALF_UP);
            BigDecimal amount = item.amount().setScale(SCALE, RoundingMode.HALF_UP);

            String reason = rejectionReason(capacity, qty, amount, item.requireGrn());
            if (reason == null) {
                capacity.reserve(qty, amount, item.requireGrn());
                changed.put(item.poLineId(), Boolean.TRUE);
                outcomes[index] = new ReservationOutcome(item, true, capacity.toSnapshot(), null);
            } else {
                outcomes[index] = new ReservationOutcome(item, false, capacity.toSnapshot(), reason);
            }
        }

        for (UUID poLineId : distinctSortedIds) {
            if (changed.containsKey(poLineId)) {
                PoLineCapacity saved = capacityRepository.saveAndFlush(locked.get(poLineId));
                eventPublisher.publishEvent(new PoLineCapacityChanged(poLineId, saved.toSnapshot()));
            }
        }
        return new ArrayList<>(List.of(outcomes));
    }

    /** null nếu giữ chỗ được; ngược lại lý do. Cùng điều kiện với PoLineCapacity.reserve. */
    static String rejectionReason(PoLineCapacity capacity, BigDecimal qty, BigDecimal amount, boolean requireGrn) {
        if (capacity.getRemainingQty().compareTo(qty) < 0 || capacity.getRemainingAmount().compareTo(amount) < 0) {
            return ReservationOutcome.PO_CAPACITY;
        }
        if (requireGrn && capacity.getAllocatedQty().add(capacity.getReservedQty()).add(qty)
                .compareTo(capacity.getReceivedQty()) > 0) {
            return ReservationOutcome.GRN_CAPACITY;
        }
        return null;
    }

    private static void requirePositive(BigDecimal value, String field) {
        if (value == null || value.signum() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Trường " + field + " phải lớn hơn 0");
        }
    }

    private static void requireNonNegative(BigDecimal value, String field) {
        if (value == null || value.signum() < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Trường " + field + " không được âm");
        }
    }
}
