package com.tmw.backend.allocation;

import com.tmw.backend.allocation.api.AllocationCapacityExceededException;
import com.tmw.backend.allocation.api.CapacitySnapshot;
import com.tmw.backend.allocation.repository.PoLineCapacityRepository;
import com.tmw.backend.allocation.service.CapacityAllocationServiceImpl;
import com.tmw.backend.purchaseorder.entity.PoLineCapacity;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

class Hikari50ThreadsConcurrencyTest {

    @Test
    void shouldHandle50ConcurrentThreadsWithoutOverAllocationAndRecordMetrics() throws InterruptedException {
        int totalThreads = 50;
        int maxAllowedWins = 10;

        PoLineCapacityRepository repo = Mockito.mock(PoLineCapacityRepository.class);
        ApplicationEventPublisher publisher = Mockito.mock(ApplicationEventPublisher.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CapacityAllocationServiceImpl service = new CapacityAllocationServiceImpl(repo, publisher, registry);

        UUID poLineId = UUID.randomUUID();
        AtomicInteger remainingSlots = new AtomicInteger(maxAllowedWins);

        PoLineCapacity capacity = Mockito.mock(PoLineCapacity.class);
        CapacitySnapshot snapshot = Mockito.mock(CapacitySnapshot.class);
        when(snapshot.remainingQty()).thenReturn(BigDecimal.ZERO);
        when(snapshot.remainingAmount()).thenReturn(BigDecimal.ZERO);
        when(capacity.toSnapshot()).thenReturn(snapshot);
        when(repo.findByPoLineId(poLineId)).thenReturn(Optional.of(capacity));

        when(repo.conditionalReserve(eq(poLineId), any(), any(), eq(false))).thenAnswer(inv -> {
            Thread.sleep(5);
            return remainingSlots.getAndUpdate(curr -> curr > 0 ? curr - 1 : 0) > 0 ? 1 : 0;
        });

        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch readyLatch = new CountDownLatch(totalThreads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(totalThreads);

        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();
        List<Long> latenciesMs = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < totalThreads; i++) {
            pool.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    long t0 = System.nanoTime();
                    service.reserve(poLineId, new BigDecimal("10.0000"), new BigDecimal("1000.0000"));
                    latenciesMs.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0));
                    successCount.incrementAndGet();
                } catch (AllocationCapacityExceededException ex) {
                    conflictCount.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        assertTrue(readyLatch.await(5, TimeUnit.SECONDS));
        startLatch.countDown();
        assertTrue(doneLatch.await(15, TimeUnit.SECONDS));
        pool.shutdownNow();

        Collections.sort(latenciesMs);
        long p95Ms = latenciesMs.isEmpty() ? 0 : latenciesMs.get((int) Math.ceil(latenciesMs.size() * 0.95) - 1);
        double metricConflicts = registry.get(CapacityAllocationServiceImpl.METRIC_CAPACITY_CONFLICT).counter().count();
        long metricTimerCount = registry.get(CapacityAllocationServiceImpl.METRIC_RESERVE_DURATION).timer().count();

        System.out.printf("=== 50-THREAD BENCHMARK === success=%d, conflicts=%d, p95=%dms, timerCount=%d%n",
                successCount.get(), conflictCount.get(), p95Ms, metricTimerCount);

        assertEquals(maxAllowedWins, successCount.get());
        assertEquals(totalThreads - maxAllowedWins, conflictCount.get());
        assertEquals((double) (totalThreads - maxAllowedWins), metricConflicts);
        assertEquals(totalThreads, metricTimerCount);
    }
}