package com.tmw.backend.allocation.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.allocation.api.AllocationCapacityExceededException;
import com.tmw.backend.allocation.api.AllocationLineRequest;
import com.tmw.backend.allocation.api.BatchReservationResult;
import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.allocation.api.CapacitySnapshot;
import com.tmw.backend.allocation.api.LineReservationResult;
import com.tmw.backend.allocation.api.PoLineCapacity;
import com.tmw.backend.allocation.api.PoLineCapacityChanged;
import com.tmw.backend.allocation.api.ReleaseResult;
import com.tmw.backend.allocation.repository.PoLineCapacityRepository;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.matching.api.MatchLineAllocationGateway;
import com.tmw.backend.matching.api.MatchLineAllocationGateway.MatchLineAllocationRecord;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PessimisticLockException;

@Service
public class CapacityAllocationServiceImpl implements CapacityAllocationService {

    public static final String METRIC_CAPACITY_CONFLICT = "tmw.allocation.capacity.conflict.total";
    public static final String METRIC_LOCK_WAIT = "tmw.allocation.lock.wait.total";
    public static final String METRIC_RESERVE_DURATION = "tmw.allocation.reserve.duration";
    public static final String METRIC_RELEASE_SKIPPED = "tmw.allocation.release.skipped.total";

    private static final String STATE_RESERVED = "RESERVED";
    private static final Set<String> LOCK_OR_TIMEOUT_SQLSTATES = Set.of("55P03", "40P01", "40001", "57014");

    private final PoLineCapacityRepository capacityRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final MeterRegistry meterRegistry;
    private final MatchLineAllocationGateway matchLineAllocationGateway;
    private final AllocationLockConfigurer lockConfigurer;
    private final Counter capacityConflictCounter;
    private final Counter lockWaitCounter;
    private final Counter releaseSkippedCounter;
    private final Timer reserveDurationTimer;
    private static final String STATE_ALLOCATED = "ALLOCATED";
    // Constructor tương thích ngược cho các unit test cũ
    public CapacityAllocationServiceImpl(
            PoLineCapacityRepository capacityRepository,
            ApplicationEventPublisher eventPublisher
    ) {
        this(capacityRepository, eventPublisher, new SimpleMeterRegistry(), null, null);
    }

    public CapacityAllocationServiceImpl(
            PoLineCapacityRepository capacityRepository,
            ApplicationEventPublisher eventPublisher,
            MeterRegistry meterRegistry
    ) {
        this(capacityRepository, eventPublisher, meterRegistry, null, null);
    }

    @Autowired
    public CapacityAllocationServiceImpl(
            PoLineCapacityRepository capacityRepository,
            ApplicationEventPublisher eventPublisher,
            MeterRegistry meterRegistry,
            MatchLineAllocationGateway matchLineAllocationGateway,
            AllocationLockConfigurer lockConfigurer
    ) {
        this.capacityRepository = capacityRepository;
        this.eventPublisher = eventPublisher;
        this.meterRegistry = (meterRegistry != null) ? meterRegistry : new SimpleMeterRegistry();
        this.matchLineAllocationGateway = matchLineAllocationGateway;
        this.lockConfigurer = lockConfigurer;
        this.capacityConflictCounter = Counter.builder(METRIC_CAPACITY_CONFLICT)
                .description("Tong so lan xung dot vuot han muc phan bo PO line")
                .register(this.meterRegistry);
        this.lockWaitCounter = Counter.builder(METRIC_LOCK_WAIT)
                .description("Tong so lan giao dich gap tranh chap hoac timeout cho khoa DB")
                .register(this.meterRegistry);
        this.releaseSkippedCounter = Counter.builder(METRIC_RELEASE_SKIPPED)
                .description("Tong so lan bo qua release lap vi match_line khong con o RESERVED")
                .register(this.meterRegistry);
        this.reserveDurationTimer = Timer.builder(METRIC_RESERVE_DURATION)
                .description("Thoi gian xu ly giu cho han muc (reserve)")
                .register(this.meterRegistry);
    }

    @Override
    @Transactional
    public CapacitySnapshot reserve(UUID poLineId, BigDecimal qty, BigDecimal amount) {
        return reserve(poLineId, qty, amount, false);
    }

    @Override
    @Transactional
    public CapacitySnapshot reserve(UUID poLineId, BigDecimal qty, BigDecimal amount, boolean requireGrn) {
        Timer.Sample sample = Timer.start(meterRegistry);
        try {
            validatePoLineId(poLineId);
            BigDecimal normQty = normalizePositive(qty, "qty");
            BigDecimal normAmount = normalizeNonNegative(amount, "amount");

            applyLockTimeoutIfConfigured();
            PoLineCapacity capacity = getCapacityForUpdateOrThrow(poLineId);
            capacity.reserve(normQty, normAmount, requireGrn);
            PoLineCapacity saved = capacityRepository.saveAndFlush(capacity);

            CapacitySnapshot snapshot = saved.toSnapshot();
            eventPublisher.publishEvent(new PoLineCapacityChanged(poLineId, snapshot));
            return snapshot;
        } catch (AllocationCapacityExceededException ex) {
            capacityConflictCounter.increment();
            throw ex;
        } catch (BusinessException ex) {
            if (ex.getErrorCode() == ErrorCode.ALLOCATION_CAPACITY_EXCEEDED) {
                capacityConflictCounter.increment();
            }
            throw ex;
        } catch (RuntimeException ex) {
            recordIfLockOrTimeout(ex);
            throw ex;
        } finally {
            sample.stop(reserveDurationTimer);
        }
    }

    @Override
    @Transactional
    public BatchReservationResult reserveBatch(List<AllocationLineRequest> items) {
        if (items == null || items.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Danh sách dòng giữ chỗ không được để trống");
        }

        // Validate toàn bộ trước khi mở khóa DB để fail fast, không giữ lock vô ích
        List<IndexedRequest> indexedRequests = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            AllocationLineRequest item = items.get(i);
            if (item == null) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Phần tử dòng giữ chỗ không được null");
            }
            validatePoLineId(item.poLineId());
            BigDecimal normQty = normalizePositive(item.qty(), "qty");
            BigDecimal normAmount = normalizeNonNegative(item.amount(), "amount");
            indexedRequests.add(new IndexedRequest(i, item.poLineId(), normQty, normAmount, item.requireGrn()));
        }

        Timer.Sample sample = Timer.start(meterRegistry);
        try {
            // Sắp xếp theo toString() (khớp thứ tự unsigned 16-byte của PostgreSQL) + tie-break theo index gốc
            indexedRequests.sort(
                    Comparator.comparing((IndexedRequest r) -> r.poLineId().toString())
                            .thenComparingInt(IndexedRequest::originalIndex)
            );

            List<UUID> distinctSortedIds = indexedRequests.stream()
                    .map(IndexedRequest::poLineId)
                    .distinct()
                    .toList();

            applyLockTimeoutIfConfigured();
            Map<UUID, PoLineCapacity> lockedCapacities = capacityRepository
                    .findAllByPoLineIdInForUpdate(distinctSortedIds)
                    .stream()
                    .collect(Collectors.toMap(PoLineCapacity::getPoLineId, Function.identity()));

            LineReservationResult[] resultsByOriginalIndex = new LineReservationResult[items.size()];
            Set<UUID> modifiedLineIds = new LinkedHashSet<>();

            for (IndexedRequest req : indexedRequests) {
                PoLineCapacity capacity = lockedCapacities.get(req.poLineId());
                if (capacity == null) {
                    resultsByOriginalIndex[req.originalIndex()] = LineReservationResult.notFound(
                            req.poLineId(), req.qty(), req.amount(), req.requireGrn()
                    );
                    continue;
                }

                LineReservationResult lineResult = capacity.tryReserve(req.qty(), req.amount(), req.requireGrn());
                resultsByOriginalIndex[req.originalIndex()] = lineResult;

                if (lineResult.reserved()) {
                    modifiedLineIds.add(req.poLineId());
                } else {
                    capacityConflictCounter.increment();
                }
            }

            if (!modifiedLineIds.isEmpty()) {
                capacityRepository.flush();
                for (UUID modifiedId : modifiedLineIds) {
                    CapacitySnapshot finalSnapshot = lockedCapacities.get(modifiedId).toSnapshot();
                    eventPublisher.publishEvent(new PoLineCapacityChanged(modifiedId, finalSnapshot));
                }
            }

            return new BatchReservationResult(List.of(resultsByOriginalIndex));
        } catch (RuntimeException ex) {
            recordIfLockOrTimeout(ex);
            throw ex;
        } finally {
            sample.stop(reserveDurationTimer);
        }
    }

    @Override
    @Transactional
    public ReleaseResult releaseForMatchLine(UUID matchLineId) {
        if (matchLineId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "matchLineId không được để trống");
        }
        if (matchLineAllocationGateway == null) {
            throw new IllegalStateException("Chưa cấu hình MatchLineAllocationGateway cho releaseForMatchLine");
        }

        try {
            // Tuân thủ nghiêm ngặt thứ tự khóa toàn cục: match_line -> po_line_capacity
            applyLockTimeoutIfConfigured();
            Optional<MatchLineAllocationRecord> lockedOpt = matchLineAllocationGateway.lockByIdForUpdate(matchLineId);
            if (lockedOpt.isEmpty()) {
                return ReleaseResult.notFound(matchLineId);
            }

            MatchLineAllocationRecord matchLine = lockedOpt.get();
            if (!STATE_RESERVED.equals(matchLine.allocationState())) {
                releaseSkippedCounter.increment();
                CapacitySnapshot currentSnapshot = capacityRepository.findByPoLineId(matchLine.poLineId())
                        .map(PoLineCapacity::toSnapshot)
                        .orElse(null);
                return ReleaseResult.skipped(
                        matchLineId,
                        matchLine.poLineId(),
                        matchLine.allocationState(),
                        currentSnapshot
                );
            }

            BigDecimal normQty = normalizePositive(matchLine.qty(), "qty");
            BigDecimal normAmount = normalizeNonNegative(matchLine.amount(), "amount");

            PoLineCapacity capacity = getCapacityForUpdateOrThrow(matchLine.poLineId());
            capacity.release(normQty, normAmount);
            PoLineCapacity saved = capacityRepository.saveAndFlush(capacity);

            int updatedRows = matchLineAllocationGateway.markReleasedIfReserved(matchLineId);
            if (updatedRows != 1) {
                throw new BusinessException(
                        ErrorCode.INVALID_STATE_TRANSITION,
                        "Không thể chuyển trạng thái RELEASED cho match_line: " + matchLineId
                );
            }

            CapacitySnapshot snapshot = saved.toSnapshot();
            eventPublisher.publishEvent(new PoLineCapacityChanged(matchLine.poLineId(), snapshot));
            return ReleaseResult.released(
                    matchLineId,
                    matchLine.poLineId(),
                    matchLine.allocationState(),
                    normQty,
                    normAmount,
                    snapshot
            );
        } catch (RuntimeException ex) {
            recordIfLockOrTimeout(ex);
            throw ex;
        }
    }

    @Override
    @Transactional
    public CapacitySnapshot confirm(UUID poLineId, BigDecimal qty, BigDecimal amount) {
        try {
            validatePoLineId(poLineId);
            BigDecimal normQty = normalizePositive(qty, "qty");
            BigDecimal normAmount = normalizeNonNegative(amount, "amount");

            applyLockTimeoutIfConfigured();
            PoLineCapacity capacity = getCapacityForUpdateOrThrow(poLineId);
            capacity.confirm(normQty, normAmount);
            PoLineCapacity saved = capacityRepository.saveAndFlush(capacity);

            CapacitySnapshot snapshot = saved.toSnapshot();
            eventPublisher.publishEvent(new PoLineCapacityChanged(poLineId, snapshot));
            return snapshot;
        } catch (RuntimeException ex) {
            recordIfLockOrTimeout(ex);
            throw ex;
        }
    }

    @Override
    @Transactional
    @Deprecated(forRemoval = false)
    public CapacitySnapshot release(UUID poLineId, BigDecimal qty, BigDecimal amount) {
        try {
            validatePoLineId(poLineId);
            BigDecimal normQty = normalizePositive(qty, "qty");
            BigDecimal normAmount = normalizeNonNegative(amount, "amount");

            applyLockTimeoutIfConfigured();
            PoLineCapacity capacity = getCapacityForUpdateOrThrow(poLineId);
            capacity.release(normQty, normAmount);
            PoLineCapacity saved = capacityRepository.saveAndFlush(capacity);

            CapacitySnapshot snapshot = saved.toSnapshot();
            eventPublisher.publishEvent(new PoLineCapacityChanged(poLineId, snapshot));
            return snapshot;
        } catch (RuntimeException ex) {
            recordIfLockOrTimeout(ex);
            throw ex;
        }
    }

    @Override
    @Transactional
    public CapacitySnapshot addReceived(UUID poLineId, BigDecimal qty, BigDecimal amount) {
        try {
            validatePoLineId(poLineId);
            BigDecimal normQty = normalizePositive(qty, "received_qty");
            BigDecimal normAmount = normalizeNonNegative(amount, "received_amount");

            applyLockTimeoutIfConfigured();
            PoLineCapacity capacity = getCapacityForUpdateOrThrow(poLineId);
            capacity.addReceived(normQty, normAmount);
            PoLineCapacity saved = capacityRepository.saveAndFlush(capacity);

            CapacitySnapshot snapshot = saved.toSnapshot();
            eventPublisher.publishEvent(new PoLineCapacityChanged(poLineId, snapshot));
            return snapshot;
        } catch (RuntimeException ex) {
            recordIfLockOrTimeout(ex);
            throw ex;
        }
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
public List<CapacitySnapshot> commitAllocation(UUID matchId) {
    try {
        applyLockTimeoutIfConfigured();
        List<MatchLineAllocationRecord> lines =
                matchLineAllocationGateway.findByMatchIdOrderedByPoLine(matchId);
        if (lines.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Match không có dòng phân bổ: " + matchId);
        }

        List<CapacitySnapshot> snapshots = new ArrayList<>(lines.size());
        for (MatchLineAllocationRecord lineRef : lines) {
            // Giữ thứ tự khóa toàn cục: match_line -> po_line_capacity (tăng dần theo po_line_id)
            MatchLineAllocationRecord locked = matchLineAllocationGateway.lockByIdForUpdate(lineRef.matchLineId())
                    .orElseThrow(() -> new BusinessException(
                            ErrorCode.RESOURCE_NOT_FOUND, "Không tìm thấy match_line: " + lineRef.matchLineId()
                    ));
            if (!STATE_RESERVED.equals(locked.allocationState())) {
                throw new BusinessException(
                        ErrorCode.INVALID_STATE_TRANSITION,
                        String.format("match_line %s đang ở trạng thái %s, chỉ commit được từ RESERVED",
                                locked.matchLineId(), locked.allocationState())
                );
            }

            BigDecimal normQty = normalizePositive(locked.qty(), "qty");
            BigDecimal normAmount = normalizeNonNegative(locked.amount(), "amount");

            PoLineCapacity capacity = getCapacityForUpdateOrThrow(locked.poLineId());
            capacity.confirm(normQty, normAmount);
            PoLineCapacity saved = capacityRepository.saveAndFlush(capacity);

            int updated = matchLineAllocationGateway.markAllocatedIfReserved(locked.matchLineId());
            if (updated != 1) {
                throw new BusinessException(
                        ErrorCode.INVALID_STATE_TRANSITION,
                        "Không thể chuyển ALLOCATED cho match_line: " + locked.matchLineId()
                );
            }

            CapacitySnapshot snapshot = saved.toSnapshot();
            eventPublisher.publishEvent(new PoLineCapacityChanged(locked.poLineId(), snapshot));
            snapshots.add(snapshot);
        }
        return snapshots;
    } catch (RuntimeException ex) {
        recordIfLockOrTimeout(ex);
        throw ex;
    }
}

@Override
@Transactional
public List<ReleaseResult> releaseAll(UUID matchId) {
    List<MatchLineAllocationRecord> lines =
            matchLineAllocationGateway.findByMatchIdOrderedByPoLine(matchId);
    List<ReleaseResult> results = new ArrayList<>(lines.size());
    for (MatchLineAllocationRecord line : lines) {
        results.add(releaseForMatchLine(line.matchLineId()));
    }
    return results;
}
        private void applyLockTimeoutIfConfigured() {
            if (lockConfigurer != null) {
                lockConfigurer.applyLocalLockTimeout();
            }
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

    private void recordIfLockOrTimeout(Throwable ex) {
        if (isLockOrTimeoutException(ex)) {
            lockWaitCounter.increment();
        }
    }

    private static boolean isLockOrTimeoutException(Throwable ex) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = ex;
        while (current != null && visited.add(current)) {
            if (current instanceof PessimisticLockingFailureException
                    || current instanceof PessimisticLockException
                    || current instanceof LockTimeoutException
                    || current instanceof QueryTimeoutException) {
                return true;
            }
            if (current instanceof SQLException sqlEx
                    && sqlEx.getSQLState() != null
                    && LOCK_OR_TIMEOUT_SQLSTATES.contains(sqlEx.getSQLState())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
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

    private record IndexedRequest(
            int originalIndex,
            UUID poLineId,
            BigDecimal qty,
            BigDecimal amount,
            boolean requireGrn
    ) {
    }
}