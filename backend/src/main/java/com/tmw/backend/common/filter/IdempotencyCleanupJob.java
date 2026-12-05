package com.tmw.backend.common.filter;

import java.time.Instant;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class IdempotencyCleanupJob {

    private final IdempotencyStore store;

 
    @Scheduled(cron = "${app.idempotency.cleanup-cron:0 0 * * * *}")
    public int cleanupExpiredKeys() {
        Instant cutoff = Instant.now().minus(IdempotencyStore.RETENTION_TTL);
        int deleted = store.deleteAllExpiredBefore(cutoff);
        if (deleted > 0) {
            log.info("IdempotencyCleanupJob: đã xóa {} bản ghi hết hạn trước {}", deleted, cutoff);
        }
        return deleted;
    }
}