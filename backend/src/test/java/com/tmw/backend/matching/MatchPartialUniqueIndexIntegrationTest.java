package com.tmw.backend.matching;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Kiểm tra ràng buộc DB của bảng match / match_line trên PostgreSQL thật.
 *
 * <p>Dùng container riêng (không kế thừa PostgresContainerBase) và chỉ chạy 2 migration của matching
 * (V1_0_5 rồi V202612121945, đúng thứ tự Flyway) trên một schema riêng cho mỗi test. Nhờ vậy test không
 * phụ thuộc vào các migration/seed của module khác, ví dụ R__01_masterdata_seed_batch_1.sql đang ghi vào
 * bảng invoice trước khi Hibernate tạo bảng đó.</p>
 */
@Testcontainers
class MatchPartialUniqueIndexIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final List<String> MIGRATIONS = List.of(
            "/db/migration/V1_0_5__create_match_tables.sql",
            "/db/migration/V202612121945__matching_align_match_tables.sql"
    );
    private static final String UNIQUE_VIOLATION = "23505";
    private static final String CHECK_VIOLATION = "23514";

    private Connection connection;
    private String schema;

    @BeforeEach
    void createIsolatedSchemaAndRunMigrations() throws Exception {
        connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        schema = "be5_it_" + UUID.randomUUID().toString().replace("-", "");
        try (Statement st = connection.createStatement()) {
            st.execute("CREATE SCHEMA " + schema);
            st.execute("SET search_path TO " + schema);
            for (String migration : MIGRATIONS) {
                st.execute(read(migration));
            }
        }
    }

    @AfterEach
    void dropSchema() throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        } finally {
            connection.close();
        }
    }

    // ------------------------------------------------------------------ uk_match_active_invoice

    @Test
    void shouldAllowOnlyOneActiveMatchPerInvoice() throws SQLException {
        UUID invoiceId = UUID.randomUUID();
        insertMatch(invoiceId, "PROPOSED");

        assertSqlState(() -> insertMatch(invoiceId, "PROPOSED"), UNIQUE_VIOLATION);
        assertSqlState(() -> insertMatch(invoiceId, "APPROVED"), UNIQUE_VIOLATION);
    }

    @Test
    void shouldAllowNewActiveMatchAfterPreviousOneRejectedOrCancelled() throws SQLException {
        UUID invoiceId = UUID.randomUUID();
        UUID first = insertMatch(invoiceId, "PROPOSED");

        updateStatus(first, "REJECTED", "Sai đơn giá dòng 2");
        UUID second = insertMatch(invoiceId, "PROPOSED");

        updateStatus(second, "CANCELLED", "Matcher hủy để ghép lại");
        assertThatCode(() -> insertMatch(invoiceId, "PROPOSED")).doesNotThrowAnyException();
    }

    @Test
    void shouldNotLimitTerminalMatchesOrOtherInvoices() {
        UUID invoiceId = UUID.randomUUID();
        assertThatCode(() -> {
            insertMatch(invoiceId, "POSTED");
            insertMatch(invoiceId, "REJECTED");
            insertMatch(invoiceId, "CANCELLED");
            insertMatch(invoiceId, "PROPOSED");
            insertMatch(UUID.randomUUID(), "PROPOSED");
        }).doesNotThrowAnyException();
    }

    // ------------------------------------------------------------------ check constraints

    @Test
    void shouldEnforceConfidenceBySource() {
        assertSqlState(() -> insertMatch(UUID.randomUUID(), "PROPOSED", "MANUAL", "0.5000"), CHECK_VIOLATION);
        assertSqlState(() -> insertMatch(UUID.randomUUID(), "PROPOSED", "AUTO", null), CHECK_VIOLATION);
        assertThatCode(() -> insertMatch(UUID.randomUUID(), "PROPOSED", "MANUAL", null)).doesNotThrowAnyException();
    }

    @Test
    void shouldRequireReasonWhenRejectedOrCancelled() throws SQLException {
        UUID matchId = insertMatch(UUID.randomUUID(), "PROPOSED");
        assertSqlState(() -> updateStatus(matchId, "REJECTED", null), CHECK_VIOLATION);
        assertSqlState(() -> updateStatus(matchId, "CANCELLED", null), CHECK_VIOLATION);
    }

    // ------------------------------------------------------------------ match_line

    @Test
    void shouldEnforceMatchLineUniquenessAndPositiveQty() throws SQLException {
        UUID matchId = insertMatch(UUID.randomUUID(), "PROPOSED");
        UUID invoiceLineId = UUID.randomUUID();
        UUID poLineId = UUID.randomUUID();

        insertLine(matchId, 1, invoiceLineId, poLineId, null, "5");

        // 2 chiều (grn_line_id null): vẫn chỉ 1 dòng cho mỗi (match, invoice_line, po_line)
        assertSqlState(() -> insertLine(matchId, 2, invoiceLineId, poLineId, null, "3"), UNIQUE_VIOLATION);
        assertSqlState(() -> insertLine(matchId, 3, UUID.randomUUID(), UUID.randomUUID(), null, "0"), CHECK_VIOLATION);
    }

    @Test
    void shouldAllowSplittingInvoiceLineAcrossGrnLinesOfSamePoLineButNotDuplicates() throws SQLException {
        UUID matchId = insertMatch(UUID.randomUUID(), "PROPOSED");
        UUID invoiceLineId = UUID.randomUUID();
        UUID poLineId = UUID.randomUUID();
        UUID grn1 = UUID.randomUUID();
        UUID grn2 = UUID.randomUUID();

        // Thiết kế mục 4.5: một dòng hóa đơn → cùng dòng PO, hai GRN khác nhau
        insertLine(matchId, 1, invoiceLineId, poLineId, grn1, "5");
        insertLine(matchId, 2, invoiceLineId, poLineId, grn2, "5");

        assertSqlState(() -> insertLine(matchId, 3, invoiceLineId, poLineId, grn1, "5"), UNIQUE_VIOLATION);
        // THREE_WAY bắt buộc có grn_line_id
        assertSqlState(() -> insertLine(matchId, 4, UUID.randomUUID(), UUID.randomUUID(), null, "5", "THREE_WAY"),
                CHECK_VIOLATION);
    }

    @Test
    void shouldDropUnusedTablesFromV105() throws SQLException {
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT count(*) FROM information_schema.tables WHERE table_schema = current_schema() "
                             + "AND table_name IN ('match_proposals', 'match_lines')")) {
            rs.next();
            assertThat(rs.getInt(1)).isEqualTo(0);
        }
    }

    // ------------------------------------------------------------------ helpers

    private UUID insertMatch(UUID invoiceId, String status) throws SQLException {
        return insertMatch(invoiceId, status, "AUTO", "0.9000");
    }

    private UUID insertMatch(UUID invoiceId, String status, String source, String confidence) throws SQLException {
        UUID id = UUID.randomUUID();
        boolean approved = status.equals("APPROVED") || status.equals("POSTED");
        boolean posted = status.equals("POSTED");
        boolean terminal = status.equals("REJECTED") || status.equals("CANCELLED");
        Timestamp now = Timestamp.from(Instant.now());

        String sql = """
                INSERT INTO match (id, invoice_id, status, source, allocation_state, overall_confidence,
                                   proposed_by, approved_by, approved_at, posted_by, posted_at, reject_reason,
                                   created_at, updated_at)
                VALUES (?, ?, ?, ?, 'NONE', ?::numeric, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setObject(1, id);
            ps.setObject(2, invoiceId);
            ps.setString(3, status);
            ps.setString(4, source);
            ps.setString(5, confidence);
            ps.setObject(6, UUID.randomUUID());
            ps.setObject(7, approved ? UUID.randomUUID() : null);
            ps.setTimestamp(8, approved ? now : null);
            ps.setObject(9, posted ? UUID.randomUUID() : null);
            ps.setTimestamp(10, posted ? now : null);
            ps.setString(11, terminal ? "Lý do kiểm thử" : null);
            ps.setTimestamp(12, now);
            ps.setTimestamp(13, now);
            ps.executeUpdate();
        }
        return id;
    }

    private void updateStatus(UUID matchId, String status, String reason) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE match SET status = ?, reject_reason = ? WHERE id = ?")) {
            ps.setString(1, status);
            ps.setString(2, reason);
            ps.setObject(3, matchId);
            ps.executeUpdate();
        }
    }

    private void insertLine(UUID matchId, int lineNo, UUID invoiceLineId, UUID poLineId, UUID grnLineId,
                            String qty) throws SQLException {
        insertLine(matchId, lineNo, invoiceLineId, poLineId, grnLineId, qty, grnLineId == null ? "TWO_WAY" : "THREE_WAY");
    }

    private void insertLine(UUID matchId, int lineNo, UUID invoiceLineId, UUID poLineId, UUID grnLineId,
                            String qty, String matchType) throws SQLException {
        String sql = """
                INSERT INTO match_line (id, match_id, line_no, invoice_line_id, po_id, po_line_id, grn_line_id,
                                        match_type, matched_qty, invoice_unit_price, po_unit_price, matched_amount,
                                        allocation_state, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::numeric, 10, 10, 50, 'NONE', now(), now())
                """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, matchId);
            ps.setInt(3, lineNo);
            ps.setObject(4, invoiceLineId);
            ps.setObject(5, UUID.randomUUID());
            ps.setObject(6, poLineId);
            ps.setObject(7, grnLineId);
            ps.setString(8, matchType);
            ps.setString(9, qty);
            ps.executeUpdate();
        }
    }

    private static void assertSqlState(SqlAction action, String expectedState) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(SQLException.class, ex ->
                        assertThat(ex.getSQLState()).isEqualTo(expectedState));
    }

    private static String read(String resource) throws IOException {
        try (InputStream in = MatchPartialUniqueIndexIntegrationTest.class.getResourceAsStream(resource)) {
            assertThat(in).as("Không tìm thấy migration %s trên classpath", resource).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @FunctionalInterface
    private interface SqlAction {
        void run() throws SQLException;
    }
}
