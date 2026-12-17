package com.tmw.backend.common.filter;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

@Repository
@RequiredArgsConstructor
public class IdempotencyStore {

    public static final String STATUS_IN_PROGRESS = "IN_PROGRESS";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final Duration RETENTION_TTL = Duration.ofHours(24);

    private final JdbcTemplate jdbcTemplate;

    public record IdempotencyRecord(
            String key,
            String actor,
            String requestHash,
            String status,
            String responseJson,
            Instant createdAt
    ) {
        public boolean isExpired(Instant now) {
            return createdAt.plus(RETENTION_TTL).isBefore(now);
        }
    }

    /**
     * Chèn bản ghi IN_PROGRESS nguyên tử. Trả về true nếu chèn thành công (luồng hiện tại được quyền xử lý).
     */
    public boolean tryAcquire(String key, String actor, String requestHash, Instant now) {
        int inserted = jdbcTemplate.update(
                """
                INSERT INTO idempotency_key (key, actor, request_hash, status, response, created_at)
                VALUES (?, ?, ?, ?, NULL, ?)
                ON CONFLICT (key, actor) DO NOTHING
                """,
                key, actor, requestHash, STATUS_IN_PROGRESS, Timestamp.from(now)
        );
        return inserted == 1;
    }

    public Optional<IdempotencyRecord> find(String key, String actor) {
        List<IdempotencyRecord> rows = jdbcTemplate.query(
                """
                SELECT key, actor, request_hash, status, response::text AS response_text, created_at
                FROM idempotency_key
                WHERE key = ? AND actor = ?
                """,
                (rs, rowNum) -> new IdempotencyRecord(
                        rs.getString("key"),
                        rs.getString("actor"),
                        rs.getString("request_hash"),
                        rs.getString("status"),
                        rs.getString("response_text"),
                        rs.getTimestamp("created_at").toInstant()
                ),
                key, actor
        );
        return rows.stream().findFirst();
    }

    public void markCompleted(String key, String actor, String responseJson) {
        jdbcTemplate.update(
                """
                UPDATE idempotency_key
                SET status = ?, response = CAST(? AS jsonb)
                WHERE key = ? AND actor = ?
                """,
                STATUS_COMPLETED, responseJson, key, actor
        );
    }

    public void releaseInProgress(String key, String actor) {
        jdbcTemplate.update(
                """
                DELETE FROM idempotency_key
                WHERE key = ? AND actor = ? AND status = ?
                """,
                key, actor, STATUS_IN_PROGRESS
        );
    }

    public void deleteExpiredRecord(String key, String actor, Instant cutoff) {
        jdbcTemplate.update(
                """
                DELETE FROM idempotency_key
                WHERE key = ? AND actor = ? AND created_at < ?
                """,
                key, actor, Timestamp.from(cutoff)
        );
    }

    public int deleteAllExpiredBefore(Instant cutoff) {
        return jdbcTemplate.update(
                "DELETE FROM idempotency_key WHERE created_at < ?",
                Timestamp.from(cutoff)
        );
    }
}