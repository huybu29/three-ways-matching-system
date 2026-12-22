package com.tmw.backend.allocation;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import static org.mockito.Mockito.when;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;

import com.tmw.backend.allocation.api.AllocationCapacityExceededException;
import com.tmw.backend.allocation.api.PoLineCapacity;
import com.tmw.backend.allocation.repository.PoLineCapacityRepository;
import com.tmw.backend.allocation.service.CapacityAllocationServiceImpl;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class AllocationMetricsTest {

    private PoLineCapacityRepository capacityRepository;
    private SimpleMeterRegistry meterRegistry;
    private CapacityAllocationServiceImpl service;

    @BeforeEach
    void setUp() {
        capacityRepository = Mockito.mock(PoLineCapacityRepository.class);
        ApplicationEventPublisher eventPublisher = Mockito.mock(ApplicationEventPublisher.class);
        meterRegistry = new SimpleMeterRegistry();
        service = new CapacityAllocationServiceImpl(capacityRepository, eventPublisher, meterRegistry);
    }

    @Test
    void shouldRecordConflictCounterAndReserveTimerWhenCapacityExceeded() {
        UUID lineId = UUID.randomUUID();
        PoLineCapacity capacity = new PoLineCapacity(lineId, new BigDecimal("10.0000"), new BigDecimal("1000.0000"));
        capacity.reserve(new BigDecimal("10.0000"), new BigDecimal("1000.0000"));
        when(capacityRepository.findByPoLineIdForUpdate(lineId)).thenReturn(Optional.of(capacity));

        assertThrows(AllocationCapacityExceededException.class,
                () -> service.reserve(lineId, new BigDecimal("5.0000"), new BigDecimal("500.0000")));

        double conflicts = meterRegistry.get(CapacityAllocationServiceImpl.METRIC_CAPACITY_CONFLICT).counter().count();
        long timerCount = meterRegistry.get(CapacityAllocationServiceImpl.METRIC_RESERVE_DURATION).timer().count();
        assertEquals(1.0, conflicts);
        assertTrue(timerCount >= 1);
    }

    @Test
    void shouldRecordLockWaitCounterWhenDbLockAcquisitionFails() {
        UUID lineId = UUID.randomUUID();
        when(capacityRepository.findByPoLineIdForUpdate(lineId))
                .thenThrow(new CannotAcquireLockException("lock wait timeout"));

        assertThrows(CannotAcquireLockException.class,
                () -> service.reserve(lineId, new BigDecimal("2.0000"), new BigDecimal("200.0000")));

        double lockWaits = meterRegistry.get(CapacityAllocationServiceImpl.METRIC_LOCK_WAIT).counter().count();
        assertEquals(1.0, lockWaits);
    }
}