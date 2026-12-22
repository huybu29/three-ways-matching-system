package com.tmw.backend.masterdata;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.seed.DemoSeedBatch3;
import com.tmw.backend.testinfra.PostgresContainerBase;

@SpringBootTest(properties = "app.seed.batch3.enabled=true")
class DemoSeedBatch3IntegrationTest extends PostgresContainerBase {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void seedsTwoHundredInvoicesCoveringEveryScenario() {
        Integer total = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM invoice WHERE invoice_series LIKE 'S3%'", Integer.class);
        assertThat(total).isEqualTo(DemoSeedBatch3.TOTAL_INVOICES);

        int perScenario = DemoSeedBatch3.TOTAL_INVOICES / DemoSeedBatch3.SCENARIOS.size();
        for (String scenario : DemoSeedBatch3.SCENARIOS) {
            Integer n = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM invoice WHERE invoice_series = ?", Integer.class, scenario);
            assertThat(n).as(scenario).isEqualTo(perScenario);
        }

        Integer wrongMstCount = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM invoice i
                JOIN supplier s ON s.id = i.supplier_id
                WHERE i.invoice_series = 'S3WRONGMST'
                  AND i.supplier_tax_code = ?
                  AND i.supplier_tax_code <> s.tax_code""", Integer.class, DemoSeedBatch3.WRONG_TAX_CODE);
        assertThat(wrongMstCount).isEqualTo(perScenario);

        for (ExceptionType type : ExceptionType.values()) {
            Integer cnt = jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM match_exception me
                    JOIN invoice i ON i.id = me.invoice_id
                    WHERE i.invoice_series LIKE 'S3%'
                      AND me.exception_type = ?
                      AND me.status = 'OPEN'""", Integer.class, type.name());
            assertThat(cnt).as(type.name()).isGreaterThanOrEqualTo(perScenario);
        }

        Integer cleanExceptions = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM match_exception me
                JOIN invoice i ON i.id = me.invoice_id
                WHERE i.invoice_series = 'S3MATCH'""", Integer.class);
        assertThat(cleanExceptions).isZero();
    }

    @Test
    void scenarioWithoutGrnHasNoReceipt() {
        Integer withGrn = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM invoice i
                JOIN goods_receipt g ON g.purchase_order_id = i.purchase_order_id
                WHERE i.invoice_series = 'S3NOGRN'""", Integer.class);
        assertThat(withGrn).isZero();
    }
}