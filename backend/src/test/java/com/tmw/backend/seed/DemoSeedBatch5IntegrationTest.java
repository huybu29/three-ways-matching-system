package com.tmw.backend.seed;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.tmw.backend.testinfra.PostgresContainerBase;

@SpringBootTest(properties = "app.seed.batch5.enabled=true")
class DemoSeedBatch5IntegrationTest extends PostgresContainerBase {

    @Autowired private DemoSeedBatch5 seeder;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("Bộ dữ liệu demo sinh đúng tám loại ngoại lệ, không lệch hạn mức và chạy lại không tạo thêm")
    void seedsEveryExceptionTypeExactlyOnce() {
        Map<String, String> expected = Map.of(
                "00000101", "PRICE_VARIANCE",
                "00000102", "QTY_VARIANCE",
                "00000103", "MISSING_GRN",
                "00000104", "DUPLICATE_INVOICE",
                "00000105", "TAX_RATE_MISMATCH",
                "00000106", "TAX_CODE_MISMATCH",
                "00000117", "CAPACITY_EXCEEDED",
                "00000108", "MISSING_PO"
        );
        assertThat(openExceptions()).isEqualTo(expected);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM po_line_capacity c
                JOIN po_line l ON l.id = c.po_line_id
                JOIN purchase_order p ON p.id = l.purchase_order_id
                WHERE p.po_number LIKE ? AND c.reserved_qty <> (
                    SELECT COALESCE(SUM(ml.matched_qty), 0) FROM match_line ml
                    WHERE ml.po_line_id = c.po_line_id AND ml.allocation_state = 'RESERVED')
                """, Integer.class, DemoSeedBatch5.PO_PREFIX + "%")).isZero();

        // Thông báo và chi tiết phải nêu ngưỡng của chính sách đã áp dụng (1,5%)
        Map<String, Object> price = jdbcTemplate.queryForMap("""
                SELECT e.message, (e.details ->> 'tolerance_threshold')::numeric AS threshold
                FROM match_exception e JOIN invoice i ON i.id = e.invoice_id
                WHERE i.invoice_series = ? AND e.exception_type = 'PRICE_VARIANCE'
                """, DemoSeedBatch5.INVOICE_SERIES);
        assertThat((String) price.get("message")).contains("(1.5000%)").doesNotContain("N/A");
        assertThat((BigDecimal) price.get("threshold")).isEqualByComparingTo("1.5");

        seeder.run(null);

        assertThat(openExceptions()).isEqualTo(expected);
    }

    private Map<String, String> openExceptions() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT i.invoice_number, e.exception_type
                FROM match_exception e JOIN invoice i ON i.id = e.invoice_id
                WHERE i.invoice_series = ? AND e.status = 'OPEN'
                """, DemoSeedBatch5.INVOICE_SERIES);
        return rows.stream().collect(Collectors.toMap(
                row -> (String) row.get("invoice_number"), row -> (String) row.get("exception_type")));
    }
}
