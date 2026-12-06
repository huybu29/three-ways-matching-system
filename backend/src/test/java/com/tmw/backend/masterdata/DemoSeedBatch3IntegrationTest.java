package com.tmw.backend.masterdata;

import com.tmw.backend.seed.DemoSeedBatch3;
import com.tmw.backend.testinfra.PostgresContainerBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "app.seed.batch3.enabled=true")
class DemoSeedBatch3IntegrationTest extends PostgresContainerBase {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void seedsTwoHundredInvoicesCoveringEveryScenario() {
        Integer total = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM invoice WHERE invoice_series LIKE 'S3%'", Integer.class);
        assertThat(total).isEqualTo(DemoSeedBatch3.TOTAL_INVOICES);

        for (String scenario : DemoSeedBatch3.SCENARIOS) {
            Integer n = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM invoice WHERE invoice_series = ?", Integer.class, scenario);
            assertThat(n).as(scenario).isEqualTo(DemoSeedBatch3.TOTAL_INVOICES / DemoSeedBatch3.SCENARIOS.size());
        }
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
