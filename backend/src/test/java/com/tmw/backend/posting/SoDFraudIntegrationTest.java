package com.tmw.backend.posting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.tmw.backend.approval.api.ApprovalDecisionCommand;
import com.tmw.backend.approval.api.ApprovalService;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.goodsreceipt.dto.CreateGoodsReceiptRequest;
import com.tmw.backend.goodsreceipt.dto.GoodsReceiptLineRequest;
import com.tmw.backend.goodsreceipt.service.GoodsReceiptService;
import com.tmw.backend.invoice.dto.CreateInvoiceRequest;
import com.tmw.backend.invoice.dto.InvoiceLineRequest;
import com.tmw.backend.invoice.dto.InvoiceResponse;
import com.tmw.backend.invoice.service.InvoiceService;
import com.tmw.backend.masterdata.dto.TolerancePolicyRequest;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.masterdata.service.TolerancePolicyService;
import com.tmw.backend.matching.api.MatchLifecycleApi;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.matching.dto.MatchRunResponse;
import com.tmw.backend.matching.service.MatchRunService;
import com.tmw.backend.posting.api.ActorPrincipal;
import com.tmw.backend.posting.api.PostMatchCommand;
import com.tmw.backend.posting.api.PostingService;
import com.tmw.backend.posting.sod.SoDGuard;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;
import com.tmw.backend.testinfra.PostgresContainerBase;
import com.tmw.backend.testinfra.TestFixtures;
@SpringBootTest
class SoDFraudIntegrationTest extends PostgresContainerBase {

    @Autowired
    private SoDGuard soDGuard;

    @Autowired
    private ApprovalService approvalService;

    @Autowired
    private PostingService postingService;

    @Autowired
    private MatchLifecycleApi matchLifecycleApi;

    @Autowired
    private SupplierRepository supplierRepository;

    @Autowired
    private TolerancePolicyService tolerancePolicyService;

    @Autowired
    private PurchaseOrderService purchaseOrderService;

    @Autowired
    private GoodsReceiptService goodsReceiptService;

    @Autowired
    private InvoiceService invoiceService;

    @Autowired
    private MatchRunService matchRunService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void fraudMatrix_blocksAllSelfActionAndInvalidStateScenarios() {
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();
        UUID userC = UUID.randomUUID();

        MatchProposal proposed = stubProposal(MatchStatus.PROPOSED, userA, null, null);
        MatchProposal approved = stubProposal(MatchStatus.APPROVED, userA, userB, null);

        // 1. Tự tạo - tự duyệt -> 403 SOD_VIOLATION
        assertThatThrownBy(() -> soDGuard.checkApprove(proposed, new ActorPrincipal(userA, "uA", Set.of("APPROVER"))))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SOD_VIOLATION);

        // 2. Tự duyệt - tự ghi sổ -> 403 SOD_VIOLATION
        assertThatThrownBy(() -> soDGuard.checkPost(approved, new ActorPrincipal(userB, "uB", Set.of("POSTER"))))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SOD_VIOLATION);

        // 3. Người tạo tự ghi sổ -> 403 SOD_VIOLATION
        assertThatThrownBy(() -> soDGuard.checkPost(approved, new ActorPrincipal(userA, "uA", Set.of("POSTER"))))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SOD_VIOLATION);

        // 4. User có cả hai vai trò (MATCHER + APPROVER + POSTER) vẫn bị chặn theo actorId
        ActorPrincipal dualRoleUserA = new ActorPrincipal(userA, "dualA", Set.of("MATCHER", "APPROVER", "POSTER"));
        assertThatThrownBy(() -> soDGuard.checkApprove(proposed, dualRoleUserA))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SOD_VIOLATION);
        assertThatThrownBy(() -> soDGuard.checkPost(approved, dualRoleUserA))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SOD_VIOLATION);

        // 5. Kịch bản sạch: A tạo, B duyệt, C ghi sổ -> không ném lỗi
        soDGuard.checkApprove(proposed, new ActorPrincipal(userB, "uB", Set.of("APPROVER")));
        soDGuard.checkPost(approved, new ActorPrincipal(userC, "uC", Set.of("POSTER")));
    }

    @Test
    void stateAndRollback_blocksJumpPostDoubleApproveDoublePostAndEditAfterPosted() {
        UUID proposerId = UUID.randomUUID();
        UUID approverId = UUID.randomUUID();
        UUID posterId = UUID.randomUUID();
        MatchProposal proposed = createIsolatedProposedMatch(proposerId);
        UUID matchId = proposed.id();

        // 6. Nhảy cóc ghi sổ khi Match còn PROPOSED -> 409 INVALID_STATE_TRANSITION
        bindIfMatch(proposed.version());
        try {
            assertThatThrownBy(() -> postingService.postMatch(
                    new PostMatchCommand(matchId, posterId, LocalDate.now(), "jump-post")))
                    .isInstanceOf(BusinessException.class)
                    .extracting("errorCode")
                    .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        } finally {
            clearIfMatch();
        }

        // Duyệt lần 1 -> APPROVED
        bindIfMatch(proposed.version());
        MatchProposal approved;
        try {
            approved = approvalService.approveMatch(new ApprovalDecisionCommand(matchId, approverId, "approve ok"));
        } finally {
            clearIfMatch();
        }
        assertThat(approved.status()).isEqualTo(MatchStatus.APPROVED);

        // 7. Duyệt 2 lần -> 409 INVALID_STATE_TRANSITION
        bindIfMatch(approved.version());
        try {
            assertThatThrownBy(() -> approvalService.approveMatch(
                    new ApprovalDecisionCommand(matchId, UUID.randomUUID(), "double approve")))
                    .isInstanceOf(BusinessException.class)
                    .extracting("errorCode")
                    .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        } finally {
            clearIfMatch();
        }

        // Post lần 1 -> POSTED
        bindIfMatch(approved.version());
        try {
            postingService.postMatch(new PostMatchCommand(matchId, posterId, LocalDate.now(), "post ok"));
        } finally {
            clearIfMatch();
        }

        MatchProposal posted = matchLifecycleApi.getMatch(matchId);
        assertThat(posted.status()).isEqualTo(MatchStatus.POSTED);

        // 8. Ghi sổ 2 lần -> 409 INVALID_STATE_TRANSITION
        bindIfMatch(posted.version());
        try {
            assertThatThrownBy(() -> postingService.postMatch(
                    new PostMatchCommand(matchId, UUID.randomUUID(), LocalDate.now(), "double post")))
                    .isInstanceOf(BusinessException.class)
                    .extracting("errorCode")
                    .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        } finally {
            clearIfMatch();
        }

        // 9. Sửa / hủy Match sau khi POSTED -> 409 INVALID_STATE_TRANSITION
        assertThatThrownBy(() -> matchLifecycleApi.markCancelled(matchId, UUID.randomUUID(), "try edit posted"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    private MatchProposal createIsolatedProposedMatch(UUID proposerId) {
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Supplier supplier = supplierRepository.saveAndFlush(TestFixtures.supplier().build());
        tolerancePolicyService.create(new TolerancePolicyRequest(
                "SoD-Policy-" + suffix,
                supplier.getId(),
                null,
                null,
                null,
                "2.0000",
                "1.5000",
                "10000.0000",
                true,
                false,
                true
        ));

        PurchaseOrder po = new PurchaseOrder(
                "PO-SOD-" + suffix,
                supplier.getId(),
                LocalDate.now().minusDays(2),
                com.tmw.backend.purchaseorder.CurrencyCode.VND
        );
        po.addLine(new PurchaseOrderLine(
                1,
                "ITEM-SOD-" + suffix,
                "Vật tư test SoD",
                new BigDecimal("10.0000"),
                new BigDecimal("100000.0000"),
                new BigDecimal("0.1000")
        ));
        po = purchaseOrderService.createOrder(po);
        UUID poLineId = po.getLines().get(0).getId();

        goodsReceiptService.create(new CreateGoodsReceiptRequest(
                "GRN-SOD-" + suffix,
                po.getId(),
                LocalDate.now().minusDays(1),
                "GRN test SoD",
                List.of(new GoodsReceiptLineRequest(poLineId, new BigDecimal("10.0000"), null))
        ));

        InvoiceResponse invoice = invoiceService.create(new CreateInvoiceRequest(
                supplier.getId(),
                po.getId(),
                "1C26TSD",
                "INV-SOD-" + suffix,
                LocalDate.now(),
                CurrencyCode.VND,
                new BigDecimal("1000000.0000"),
                new BigDecimal("100000.0000"),
                new BigDecimal("1100000.0000"),
                List.of(new InvoiceLineRequest(
                        1,
                        poLineId,
                        "ITEM-SOD-" + suffix,
                        "Vật tư test SoD",
                        new BigDecimal("10.0000"),
                        new BigDecimal("100000.0000"),
                        new BigDecimal("0.1000")
                ))
        ));

        MatchRunResponse run = matchRunService.runAutoMatch(invoice.id(), proposerId);
        assertThat(run.match()).isNotNull();
        return run.match();
    }

    private static MatchProposal stubProposal(MatchStatus status, UUID proposedBy, UUID approvedBy, UUID postedBy) {
        return new MatchProposal(
                UUID.randomUUID(),
                UUID.randomUUID(),
                status,
                null,
                null,
                BigDecimal.ONE,
                UUID.randomUUID(),
                false,
                null,
                proposedBy,
                approvedBy,
                postedBy,
                0L,
                java.util.List.of()
        );
    }
    private static final String IF_MATCH_ATTR =
        "com.tmw.backend.common.etag.IfMatchContext.EXPECTED_VERSION";

private static void bindIfMatch(long expectedVersion) {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setAttribute(IF_MATCH_ATTR, expectedVersion);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
}

private static void clearIfMatch() {
    RequestContextHolder.resetRequestAttributes();
}
}