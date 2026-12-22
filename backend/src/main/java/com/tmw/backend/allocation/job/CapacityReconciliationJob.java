package com.tmw.backend.allocation.job;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.tmw.backend.allocation.service.CapacityReconciliationService;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
        prefix = "tmw.allocation.reconciliation",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class CapacityReconciliationJob {

    private final CapacityReconciliationService reconciliationService;

    @Scheduled(cron = "${tmw.allocation.reconciliation.cron:0 0/15 * * * *}")
    public void run() {
        reconciliationService.reconcileNow();
    }
}