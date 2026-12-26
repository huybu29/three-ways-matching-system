package com.tmw.backend.matching;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.matching.api.MatchSource;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.matching.entity.Match;
import com.tmw.backend.matching.repository.MatchProposalRepository;
import com.tmw.backend.testinfra.PostgresContainerBase;
import com.tmw.backend.testinfra.TestFixtures;

@SpringBootTest
class MatchPartialUniqueIndexIntegrationTest extends PostgresContainerBase {

    @Autowired
    private SupplierRepository supplierRepository;

    @Autowired
    private InvoiceRepository invoiceRepository;

    @Autowired
    private MatchProposalRepository matchProposalRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void shouldRejectSecondActiveMatchButAllowRematchAfterCancelOrReject() {
        Invoice invoice = createInvoice();
        UUID proposer = UUID.randomUUID();

        Match first = new Match(invoice.getId(), MatchSource.AUTO, null, BigDecimal.ONE, proposer);
        first = matchProposalRepository.saveAndFlush(first);

        // 1. Tạo đối chiếu thứ 2 cùng invoice khi bản 1 còn PROPOSED -> vi phạm partial unique index
        Match duplicateActive = new Match(invoice.getId(), MatchSource.MANUAL, null, BigDecimal.ONE, proposer);
        assertThatThrownBy(() -> matchProposalRepository.saveAndFlush(duplicateActive))
                .isInstanceOf(DataIntegrityViolationException.class);

        // 2. Hủy bản 1 -> cho phép tạo đề xuất mới cho cùng invoice
        jdbcTemplate.update(
                "UPDATE match SET status = 'CANCELLED', summary_reason = 'cancel for rematch' WHERE id = ?",
                first.getId()
        );

        Match rematch = new Match(invoice.getId(), MatchSource.MANUAL, null, BigDecimal.ONE, proposer);
        rematch = matchProposalRepository.saveAndFlush(rematch);
        assertThat(rematch.getId()).isNotNull();
        assertThat(rematch.getId()).isNotEqualTo(first.getId());

        // 3. Từ chối bản 2 -> cho phép tạo bản 3
        jdbcTemplate.update(
                "UPDATE match SET status = 'REJECTED', summary_reason = 'reject for rematch' WHERE id = ?",
                rematch.getId()
        );

        Match third = new Match(invoice.getId(), MatchSource.AUTO, null, BigDecimal.ONE, proposer);
        third = matchProposalRepository.saveAndFlush(third);
        assertThat(third.getStatus()).isEqualTo(MatchStatus.PROPOSED);
    }

    @Test
    void shouldEnforceSoDChecksActorTrailAndPostedImmutabilityAtDbLevel() {
        Invoice invoice = createInvoice();
        UUID proposer = UUID.randomUUID();
        UUID approver = UUID.randomUUID();
        UUID poster = UUID.randomUUID();

        // Tự duyệt -> bị chặn bởi chk_match_sod_approver
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO match (invoice_id, status, proposed_by, approved_by) VALUES (?, 'APPROVED', ?, ?)",
                invoice.getId(), proposer, proposer
        )).isInstanceOf(DataIntegrityViolationException.class);

        // Tự hạch toán (trùng approver) -> bị chặn bởi chk_match_sod_poster
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO match (invoice_id, status, proposed_by, approved_by, posted_by) VALUES (?, 'POSTED', ?, ?, ?)",
                invoice.getId(), proposer, approver, approver
        )).isInstanceOf(DataIntegrityViolationException.class);

        // Người đề xuất tự hạch toán -> bị chặn bởi chk_match_sod_poster
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO match (invoice_id, status, proposed_by, approved_by, posted_by) VALUES (?, 'POSTED', ?, ?, ?)",
                invoice.getId(), proposer, approver, proposer
        )).isInstanceOf(DataIntegrityViolationException.class);

        // Nhảy trạng thái POSTED khi thiếu approved_by -> bị chặn bởi chk_match_status_actors
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO match (invoice_id, status, proposed_by, approved_by, posted_by) VALUES (?, 'POSTED', ?, NULL, ?)",
                invoice.getId(), proposer, poster
        )).isInstanceOf(DataIntegrityViolationException.class);

        // Vòng đời hợp lệ: PROPOSED -> APPROVED -> POSTED với 3 actor khác nhau
        UUID matchId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO match (id, invoice_id, status, proposed_by) VALUES (?, ?, 'PROPOSED', ?)",
                matchId, invoice.getId(), proposer
        );
        jdbcTemplate.update(
                "UPDATE match SET status = 'APPROVED', approved_by = ? WHERE id = ?",
                approver, matchId
        );
        jdbcTemplate.update(
                "UPDATE match SET status = 'POSTED', posted_by = ? WHERE id = ?",
                poster, matchId
        );

        // Không được tạo thêm match active khác khi hóa đơn đã POSTED
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO match (invoice_id, status, proposed_by) VALUES (?, 'PROPOSED', ?)",
                invoice.getId(), proposer
        )).isInstanceOf(DataIntegrityViolationException.class);

        // Không được UPDATE hoặc DELETE match đã POSTED (trigger trg_match_immutable_when_posted)
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE match SET summary_reason = 'tampered' WHERE id = ?",
                matchId
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "DELETE FROM match WHERE id = ?",
                matchId
        )).isInstanceOf(DataAccessException.class);
    }

    private Invoice createInvoice() {
        Supplier supplier = supplierRepository.saveAndFlush(TestFixtures.supplier().build());
        Invoice invoice = new Invoice(
                supplier.getId(),
                null,
                "1C26TMM",
                String.format("%07d", TestFixtures.nextSeq()),
                LocalDate.now(),
                CurrencyCode.VND,
                UUID.randomUUID()
        );
        invoice.addLine(new InvoiceLine(
                1,
                null,
                "ITEM-MATCH-IDX",
                "Vật tư test partial unique index match",
                new BigDecimal("5.0000"),
                new BigDecimal("10000.0000"),
                new BigDecimal("0.1000")
        ));
        return invoiceRepository.saveAndFlush(invoice);
    }
}
