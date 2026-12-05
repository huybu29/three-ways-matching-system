package com.tmw.backend.matchexception.config;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class MatchExceptionPartialIndexInitializer {

    private final JdbcTemplate jdbcTemplate;

    @EventListener(ApplicationReadyEvent.class)
    public void ensurePartialUniqueIndex() {
        try {
            jdbcTemplate.execute("""
                    CREATE UNIQUE INDEX IF NOT EXISTS uq_match_exception_open_natural_key
                    ON match_exception (
                        invoice_id,
                        COALESCE(invoice_line_id, '00000000-0000-0000-0000-000000000000'::uuid),
                        COALESCE(po_line_id, '00000000-0000-0000-0000-000000000000'::uuid),
                        exception_type
                    )
                    WHERE status = 'OPEN'
                    """);

            jdbcTemplate.execute("""
                    CREATE INDEX IF NOT EXISTS idx_match_exception_invoice_status
                    ON match_exception (invoice_id, status)
                    """);
        } catch (Exception ex) {
            log.warn("Bỏ qua khởi tạo partial unique index cho match_exception: {}", ex.getMessage());
        }
    }
}