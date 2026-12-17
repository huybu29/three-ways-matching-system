package com.tmw.backend.matching;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceLifecycleApi;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.matching.api.MatchLifecycleApi;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.matching.api.MatchSource;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.matching.api.MatchType;
import com.tmw.backend.matching.entity.Match;
import com.tmw.backend.matching.entity.MatchLine;
import com.tmw.backend.matching.repository.MatchProposalRepository;
import com.tmw.backend.matching.service.MatchStateMachine;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
class MatchInvoiceLifecycleMatrixIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void registerPgProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private SupplierRepository supplierRepository;

    @Autowired
    private PurchaseOrderService purchaseOrderService;

    @Autowired
    private InvoiceRepository invoiceRepository;

    @Autowired
    private InvoiceLifecycleApi invoiceLifecycleApi;

    @Autowired
    private MatchProposalRepository matchProposalRepository;

    @Autowired
    private MatchLifecycleApi matchLifecycleApi;

    @Autowired
    private MatchStateMachine matchStateMachine;

    private record TestFixture(UUID invoiceId, UUID matchId, UUID proposerId) {
    }

    @Test
    @DisplayName("Ma trận ánh xạ chuẩn: PROPOSED->MATCHED, APPROVED->APPROVED, POSTED->POSTED")
    void happyPathMatrix_proposedApprovedPosted() {
        TestFixture fx = createProposedFixture("HAPPY");

        // 1. Match PROPOSED -> Invoice MATCHED
        MatchProposal proposed = matchLifecycleApi.markProposed(fx.matchId());
        assertThat(proposed.status()).isEqualTo(MatchStatus.PROPOSED);
        assertThat(getInvoiceStatus(fx.invoiceId())).isEqualTo(InvoiceStatus.MATCHED);

        // 2. Match APPROVED -> Invoice APPROVED
        UUID approverId = UUID.randomUUID();
        MatchProposal approved = matchLifecycleApi.markApproved(fx.matchId(), approverId, "Khớp chứng từ 3 chiều");
        assertThat(approved.status()).isEqualTo(MatchStatus.APPROVED);
        assertThat(approved.approvedBy()).isEqualTo(approverId);
        assertThat(getInvoiceStatus(fx.invoiceId())).isEqualTo(InvoiceStatus.APPROVED);

        // 3. Match POSTED -> Invoice POSTED
        UUID posterId = UUID.randomUUID();
        MatchProposal posted = matchLifecycleApi.markPosted(fx.matchId(), posterId);
        assertThat(posted.status()).isEqualTo(MatchStatus.POSTED);
        assertThat(posted.postedBy()).isEqualTo(posterId);
        assertThat(getInvoiceStatus(fx.invoiceId())).isEqualTo(InvoiceStatus.POSTED);
    }

    @Test
    @DisplayName("Ma trận nhánh từ chối & hủy: PROPOSED/APPROVED -> REJECTED (Invoice REJECTED) và CANCELLED (Invoice RECEIVED)")
    void rejectAndCancelMatrix_updatesInvoiceAccurately() {
        // Nhánh 1: PROPOSED -> REJECTED => Invoice REJECTED
        TestFixture fxRejectFromProposed = createProposedFixture("REJ-PROP");
        matchLifecycleApi.markProposed(fxRejectFromProposed.matchId());

        MatchProposal rejected1 = matchLifecycleApi.markRejected(
                fxRejectFromProposed.matchId(), UUID.randomUUID(), "Sai đơn giá hợp đồng"
        );
        assertThat(rejected1.status()).isEqualTo(MatchStatus.REJECTED);
        assertThat(getInvoiceStatus(fxRejectFromProposed.invoiceId())).isEqualTo(InvoiceStatus.REJECTED);

        // Nhánh 2: APPROVED -> REJECTED => Invoice REJECTED
        TestFixture fxRejectFromApproved = createProposedFixture("REJ-APPR");
        matchLifecycleApi.markProposed(fxRejectFromApproved.matchId());
        matchLifecycleApi.markApproved(fxRejectFromApproved.matchId(), UUID.randomUUID(), "Duyệt lần 1");

        MatchProposal rejected2 = matchLifecycleApi.markRejected(
                fxRejectFromApproved.matchId(), UUID.randomUUID(), "Phát hiện sai sót trước khi ghi sổ"
        );
        assertThat(rejected2.status()).isEqualTo(MatchStatus.REJECTED);
        assertThat(getInvoiceStatus(fxRejectFromApproved.invoiceId())).isEqualTo(InvoiceStatus.REJECTED);

        // Nhánh 3: PROPOSED -> CANCELLED => Invoice về RECEIVED để chạy lại
        TestFixture fxCancelFromProposed = createProposedFixture("CAN-PROP");
        matchLifecycleApi.markProposed(fxCancelFromProposed.matchId());

        MatchProposal cancelled1 = matchLifecycleApi.markCancelled(
                fxCancelFromProposed.matchId(), UUID.randomUUID(), "Hủy để chạy lại đối chiếu"
        );
        assertThat(cancelled1.status()).isEqualTo(MatchStatus.CANCELLED);
        assertThat(getInvoiceStatus(fxCancelFromProposed.invoiceId())).isEqualTo(InvoiceStatus.RECEIVED);

        // Nhánh 4: APPROVED -> CANCELLED => Invoice về RECEIVED để chạy lại
        TestFixture fxCancelFromApproved = createProposedFixture("CAN-APPR");
        matchLifecycleApi.markProposed(fxCancelFromApproved.matchId());
        matchLifecycleApi.markApproved(fxCancelFromApproved.matchId(), UUID.randomUUID(), "Duyệt nhầm");

        MatchProposal cancelled2 = matchLifecycleApi.markCancelled(
                fxCancelFromApproved.matchId(), UUID.randomUUID(), "Thu hồi phê duyệt và chạy lại"
        );
        assertThat(cancelled2.status()).isEqualTo(MatchStatus.CANCELLED);
        assertThat(getInvoiceStatus(fxCancelFromApproved.invoiceId())).isEqualTo(InvoiceStatus.RECEIVED);
    }

    @Test
    @DisplayName("Toàn bộ ma trận chuyển trạng thái sai của Match phải ném INVALID_STATE_TRANSITION")
    void invalidMatchTransitions_throwInvalidStateTransition() {
        UUID actorId = UUID.randomUUID();

        // 1. Từ PROPOSED: không thể nhảy thẳng sang POSTED hoặc PROPOSED
        TestFixture fxProposed = createProposedFixture("INV-PROP");
        matchLifecycleApi.markProposed(fxProposed.matchId());

        assertThatThrownBy(() -> matchLifecycleApi.markPosted(fxProposed.matchId(), actorId))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        assertThatThrownBy(() -> matchStateMachine.transition(
                matchProposalRepository.findById(fxProposed.matchId()).orElseThrow(),
                MatchStatus.PROPOSED, actorId, null
        ))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        assertThat(getInvoiceStatus(fxProposed.invoiceId())).isEqualTo(InvoiceStatus.MATCHED);

        // 2. Từ APPROVED: không thể phê duyệt lặp hoặc quay lại PROPOSED
        matchLifecycleApi.markApproved(fxProposed.matchId(), actorId, "OK");
        assertThatThrownBy(() -> matchLifecycleApi.markApproved(fxProposed.matchId(), actorId, "Duyệt lại"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        assertThatThrownBy(() -> matchLifecycleApi.markProposed(fxProposed.matchId()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        // 3. Từ POSTED (bất biến): cấm mọi chuyển trạng thái
        matchLifecycleApi.markPosted(fxProposed.matchId(), UUID.randomUUID());
        assertAllOutgoingTransitionsRejected(fxProposed.matchId(), InvoiceStatus.POSTED);

        // 4. Từ REJECTED (trạng thái kết thúc): cấm mọi chuyển trạng thái
        TestFixture fxRejected = createProposedFixture("INV-REJ");
        matchLifecycleApi.markProposed(fxRejected.matchId());
        matchLifecycleApi.markRejected(fxRejected.matchId(), actorId, "Từ chối");
        assertAllOutgoingTransitionsRejected(fxRejected.matchId(), InvoiceStatus.REJECTED);

        // 5. Từ CANCELLED (trạng thái kết thúc): cấm mọi chuyển trạng thái
        TestFixture fxCancelled = createProposedFixture("INV-CAN");
        matchLifecycleApi.markProposed(fxCancelled.matchId());
        matchLifecycleApi.markCancelled(fxCancelled.matchId(), actorId, "Hủy");
        assertAllOutgoingTransitionsRejected(fxCancelled.matchId(), InvoiceStatus.RECEIVED);
    }

    @Test
    @DisplayName("Tính nguyên tử transaction: khi Invoice chuyển trạng thái sai (VD: đã VOID), Match tự động rollback")
    void atomicity_whenInvoiceTransitionFails_matchTransitionRollsBack() {
        TestFixture fx = createProposedFixture("ROLLBACK");
        // Hóa đơn bị VOID độc lập -> không thể chuyển sang APPROVED
        invoiceLifecycleApi.markVoid(fx.invoiceId(), "Hóa đơn đã hủy trên cổng thuế");

        assertThatThrownBy(() -> matchLifecycleApi.markApproved(fx.matchId(), UUID.randomUUID(), "Thử duyệt"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        // Match phải vẫn ở PROPOSED (không bị lưu nhầm sang APPROVED)
        MatchProposal reloadedMatch = matchLifecycleApi.getMatch(fx.matchId());
        assertThat(reloadedMatch.status()).isEqualTo(MatchStatus.PROPOSED);
        assertThat(reloadedMatch.approvedBy()).isNull();
        assertThat(getInvoiceStatus(fx.invoiceId())).isEqualTo(InvoiceStatus.VOID);
    }

    private void assertAllOutgoingTransitionsRejected(UUID matchId, InvoiceStatus expectedInvoiceStatus) {
        UUID actorId = UUID.randomUUID();
        UUID invoiceId = matchLifecycleApi.getMatch(matchId).invoiceId();

        assertThatThrownBy(() -> matchLifecycleApi.markProposed(matchId))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        assertThatThrownBy(() -> matchLifecycleApi.markApproved(matchId, actorId, "Invalid"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        assertThatThrownBy(() -> matchLifecycleApi.markPosted(matchId, actorId))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        assertThatThrownBy(() -> matchLifecycleApi.markRejected(matchId, actorId, "Invalid"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        assertThatThrownBy(() -> matchLifecycleApi.markCancelled(matchId, actorId, "Invalid"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        assertThat(getInvoiceStatus(invoiceId)).isEqualTo(expectedInvoiceStatus);
    }

    private InvoiceStatus getInvoiceStatus(UUID invoiceId) {
        return invoiceRepository.findById(invoiceId).orElseThrow().getStatus();
    }

    private TestFixture createProposedFixture(String tag) {
        String suffix = tag + "-" + UUID.randomUUID().toString().substring(0, 6);
        Supplier supplier = supplierRepository.save(new Supplier(
                "SUP-" + suffix,
                "NCC " + suffix,
                // MST phải đủ 10 chữ số (Supplier.TAX_CODE_PATTERN) → đệm số 0
                "010" + String.format("%07d", Math.floorMod(suffix.hashCode(), 10_000_000)),
                "TP. HCM"
        ));

        PurchaseOrder po = new PurchaseOrder(
                "PO-" + suffix,
                supplier.getId(),
                LocalDate.of(2026, 11, 1),
                com.tmw.backend.purchaseorder.CurrencyCode.VND
        );
        po.addLine(new PurchaseOrderLine(
                1, "ITEM-01", "Hàng hóa mẫu",
                new BigDecimal("10.0000"), new BigDecimal("100000.0000"), new BigDecimal("0.1000")
        ));
        PurchaseOrder savedPo = purchaseOrderService.createOrder(po);
        PurchaseOrderLine poLine = savedPo.getLines().get(0);

        UUID creatorId = UUID.randomUUID();
        Invoice invoice = new Invoice(
                supplier.getId(),
                savedPo.getId(),
                "1C26TAA",
                "INV-" + suffix,
                LocalDate.of(2026, 11, 5),
                CurrencyCode.VND,
                creatorId
        );
        invoice.addLine(new InvoiceLine(
                1, poLine.getId(), "ITEM-01", "Hàng hóa mẫu",
                new BigDecimal("10.0000"), new BigDecimal("100000.0000"), new BigDecimal("0.1000")
        ));
        Invoice savedInvoice = invoiceRepository.saveAndFlush(invoice);
        UUID invoiceLineId = savedInvoice.getLines().get(0).getId();

        UUID proposerId = UUID.randomUUID();
        Match match = new Match(
                savedInvoice.getId(),
                MatchSource.AUTO,
                null,
                new BigDecimal("0.9800"),
                proposerId
        );
        match.addLine(new MatchLine(
                invoiceLineId,
                savedPo.getId(),
                poLine.getId(),
                null,
                MatchType.TWO_WAY,
                new BigDecimal("10.0000"),
                new BigDecimal("100000.0000"),
                new BigDecimal("100000.0000")
        ));
        Match savedMatch = matchProposalRepository.saveAndFlush(match);

        return new TestFixture(savedInvoice.getId(), savedMatch.getId(), proposerId);
    }
}