package com.tmw.backend.allocation.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@ConfigurationProperties(prefix = "tmw.allocation")
public class AllocationProperties {

    private long lockTimeoutMs = 3000L;
    private Reconciliation reconciliation = new Reconciliation();

    @Getter
    @Setter
    public static class Reconciliation {
        private boolean enabled = true;
        private String cron = "0 0/15 * * * *";
    }
}