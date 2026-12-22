package com.tmw.backend.allocation.service;

import org.springframework.stereotype.Component;

import com.tmw.backend.allocation.config.AllocationProperties;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Đặt lock_timeout cục bộ theo transaction hiện tại bằng set_config(..., true) trước SELECT ... FOR UPDATE.
 * Không dựa vào @QueryHint("jakarta.persistence.lock.timeout") vì Hibernate trên PostgreSQL bỏ qua giá trị dương
 * hoặc từng ghi nhận lỗi phát set local sau câu lệnh khóa (spring-data-jpa#4244).
 */
@Component
public class AllocationLockConfigurer {

    private final long lockTimeoutMs;

    @PersistenceContext
    private EntityManager entityManager;

    public AllocationLockConfigurer(AllocationProperties properties) {
        long configured = (properties != null) ? properties.getLockTimeoutMs() : 3000L;
        if (configured <= 0) {
            throw new IllegalArgumentException("tmw.allocation.lock-timeout-ms phải lớn hơn 0");
        }
        this.lockTimeoutMs = configured;
    }

    public void applyLocalLockTimeout() {
        entityManager.createNativeQuery("SELECT set_config('lock_timeout', :timeoutVal, true)")
                .setParameter("timeoutVal", lockTimeoutMs + "ms")
                .getSingleResult();
    }

    public long getLockTimeoutMs() {
        return lockTimeoutMs;
    }
}