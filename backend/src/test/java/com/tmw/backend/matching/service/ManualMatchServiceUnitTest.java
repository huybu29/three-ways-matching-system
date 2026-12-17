package com.tmw.backend.matching.service;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.InOrder;
import org.mockito.Mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.tmw.backend.allocation.api.AllocationCapacityExceededException;
import com.tmw.backend.allocation.api.AllocationLineRequest;
import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.allocation.api.CapacitySnapshot;
import com.tmw.backend.audit.api.AuditContextHolder;
import com.tmw.backend.audit.api.Audited;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.common.etag.IfMatchContext;
import com.tmw.backend.common.pagination.CursorResponse;
import com.tmw.backend.goodsreceipt.repository.GoodsReceiptRepository;
import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.identity.domain.Role;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.matching.api.AllocationState;
import com.tmw.backend.matching.api.MatchLifecycleApi;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.matching.api.MatchSource;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.matching.api.MatchType;
import com.tmw.backend.matching.dto.CancelMatchRequest;
import com.tmw.backend.matching.dto.ManualMatchRequest;
import com.tmw.backend.matching.dto.ManualMatchRequest.ManualAllocationLineRequest;
import com.tmw.backend.matching.dto.MatchProposalResponse;
import com.tmw.backend.matching.entity.Match;
import com.tmw.backend.matching.entity.MatchLine;
import com.tmw.backend.matching.repository.ManualMatchQueryRepository;
import com.tmw.backend.matching.repository.MatchProposalRepository;
import com.tmw.backend.matching.variance.VarianceCalculator;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.repository.PurchaseOrderRepository;

@ExtendWith(MockitoExtension.class)
class ManualMatchServiceUnitTest {

    private static final UUID MATCHER_ID = UUID.fromString("00000000-0000-0000-0000-000000000010");

    @Mock
    private MatchProposalRepository matchProposalRepository;
    @Mock
    private ManualMatchQueryRepository manualMatchQueryRepository;
    @Mock
    private InvoiceRepository invoiceRepository;
    @Mock
    private PurchaseOrderRepository purchaseOrderRepository;
    @Mock
    private GoodsReceiptRepository goodsReceiptRepository;
    @Mock
    private CapacityAllocationService capacityAllocationService;
    @Mock
    private MatchLifecycleApi matchLifecycleApi;

    private ManualMatchService manualMatchService;

    @BeforeEach
    void setUp() {
        manualMatchService = new ManualMatchService(
                matchProposalRepository,
                manualMatchQueryRepository,
                invoiceRepository,
                purchaseOrderRepository,
                goodsReceiptRepository,
                capacityAllocationService,
                matchLifecycleApi,
                new VarianceCalculator()
        );
        authenticateAs(MATCHER_ID, Set.of(Role.MATCHER));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        AuditContextHolder.clear();
    }

    @Test
    void shouldCreateManualMatchReserveInAscendingPoLineOrderAndSyncInvoiceToMatched() {
        UUID invoiceId = UUID.randomUUID();
        UUID invLineId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID poLineLow = UUID.fromString("00000000-0000-0000-0000-000000000100");
        UUID poLineHigh = UUID.fromString("00000000-0000-0000-0000-000000000200");

        Invoice invoice = buildInvoice(invoiceId, invLineId, new BigDecimal("10.0000"), new BigDecimal("100000.0000"));
        PurchaseOrder po = buildPurchaseOrder(poId);
        PurchaseOrderLine lineLow = buildPoLine(po, poLineLow, 1, new BigDecimal("10.0000"), new BigDecimal("100000.0000"));
        PurchaseOrderLine lineHigh = buildPoLine(po, poLineHigh, 2, new BigDecimal("10.0000"), new BigDecimal("100000.0000"));

        when(invoiceRepository.findWithLinesById(invoiceId)).thenReturn(Optional.of(invoice));
        when(matchProposalRepository.existsByInvoiceIdAndStatusIn(eq(invoiceId), any())).thenReturn(false);
        when(purchaseOrderRepository.findLinesWithPoByIds(any())).thenReturn(List.of(lineHigh, lineLow));
        when(capacityAllocationService.reserveBatch(anyList())).thenReturn(List.of());
        when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(matchProposalRepository.saveAndFlush(any(Match.class))).thenAnswer(inv -> {
            Match m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(m, "version", 0L);
            return m;
        });
        when(matchProposalRepository.findWithLinesById(any(UUID.class))).thenReturn(Optional.empty());

        // Gửi theo thứ tự poLineHigh trước, poLineLow sau để kiểm tra sắp xếp tăng dần chống deadlock
        ManualMatchRequest request = new ManualMatchRequest(
                invoiceId,
                List.of(
                        new ManualAllocationLineRequest(invLineId, poLineHigh, null, new BigDecimal("4.0000"), new BigDecimal("400000.0000")),
                        new ManualAllocationLineRequest(invLineId, poLineLow, null, new BigDecimal("6.0000"), new BigDecimal("600000.0000"))
                ),
                false
        );

        MatchProposalResponse response = manualMatchService.createManualMatch(request);

        assertThat(response.source()).isEqualTo(MatchSource.MANUAL);
        assertThat(response.status()).isEqualTo(MatchStatus.PROPOSED);
        assertThat(response.allocationState()).isEqualTo(AllocationState.RESERVED);
        assertThat(response.proposedBy()).isEqualTo(MATCHER_ID);
        assertThat(response.lineCount()).isEqualTo(2);
        assertThat(response.totalMatchedAmount()).isEqualByComparingTo("1000000.0000");
        assertThat(response.toEtag()).isEqualTo("\"0\"");
        assertThat(invoice.getLines().get(0).getMatchedQty()).isEqualByComparingTo("10.0000");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AllocationLineRequest>> captor = ArgumentCaptor.forClass(List.class);
        verify(capacityAllocationService).reserveBatch(captor.capture());
        List<AllocationLineRequest> reservedItems = captor.getValue();
        assertThat(reservedItems).extracting(AllocationLineRequest::poLineId)
                .containsExactly(poLineLow, poLineHigh);
        verify(matchLifecycleApi).markProposed(response.id());
    }

    @Test
    void shouldThrow409AllocationCapacityExceededWithCapacitySnapshotWhenOverCapacity() {
        UUID invoiceId = UUID.randomUUID();
        UUID invLineId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID poLineId = UUID.randomUUID();

        Invoice invoice = buildInvoice(invoiceId, invLineId, new BigDecimal("10.0000"), new BigDecimal("100000.0000"));
        PurchaseOrder po = buildPurchaseOrder(poId);
        PurchaseOrderLine poLine = buildPoLine(po, poLineId, 1, new BigDecimal("5.0000"), new BigDecimal("100000.0000"));

        CapacitySnapshot snapshot = new CapacitySnapshot(
                poLineId,
                new BigDecimal("5.0000"), BigDecimal.ZERO, new BigDecimal("3.0000"),
                new BigDecimal("5.0000"), new BigDecimal("2.0000"),
                new BigDecimal("500000.0000"), BigDecimal.ZERO, new BigDecimal("300000.0000"),
                new BigDecimal("500000.0000"), new BigDecimal("200000.0000")
        );

        when(invoiceRepository.findWithLinesById(invoiceId)).thenReturn(Optional.of(invoice));
        when(matchProposalRepository.existsByInvoiceIdAndStatusIn(eq(invoiceId), any())).thenReturn(false);
        when(purchaseOrderRepository.findLinesWithPoByIds(any())).thenReturn(List.of(poLine));
        when(capacityAllocationService.reserveBatch(anyList())).thenThrow(
                new AllocationCapacityExceededException(snapshot, new BigDecimal("5.0000"), new BigDecimal("500000.0000"))
        );

        ManualMatchRequest request = new ManualMatchRequest(
                invoiceId,
                List.of(new ManualAllocationLineRequest(invLineId, poLineId, null, new BigDecimal("5.0000"), null)),
                false
        );

        assertThatThrownBy(() -> manualMatchService.createManualMatch(request))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ALLOCATION_CAPACITY_EXCEEDED);
                    assertThat(ex.getCapacity()).isEqualTo(snapshot);
                });

        verify(matchProposalRepository, never()).saveAndFlush(any(Match.class));
        verify(matchLifecycleApi, never()).markProposed(any());
    }

    @Test
    void shouldCancelMatchReleaseReservedCapacityInOrderAndResetInvoice() {
        UUID matchId = UUID.randomUUID();
        UUID invoiceId = UUID.randomUUID();
        UUID poLineLow = UUID.fromString("00000000-0000-0000-0000-000000000100");
        UUID poLineHigh = UUID.fromString("00000000-0000-0000-0000-000000000200");

        Match match = new Match(invoiceId, MatchSource.MANUAL, null, BigDecimal.ONE, MATCHER_ID);
        ReflectionTestUtils.setField(match, "id", matchId);
        ReflectionTestUtils.setField(match, "version", 2L);
        match.addLine(new MatchLine(UUID.randomUUID(), UUID.randomUUID(), poLineHigh, null, MatchType.TWO_WAY,
                new BigDecimal("2.0000"), new BigDecimal("100000.0000"), new BigDecimal("100000.0000")));
        match.addLine(new MatchLine(UUID.randomUUID(), UUID.randomUUID(), poLineLow, null, MatchType.TWO_WAY,
                new BigDecimal("3.0000"), new BigDecimal("100000.0000"), new BigDecimal("100000.0000")));
        match.markReserved();

        MatchProposal cancelledProposal = new MatchProposal(
                matchId, invoiceId, MatchStatus.CANCELLED, MatchSource.MANUAL, AllocationState.RELEASED,
                BigDecimal.ONE, null, false, "Hủy để ghép lại", MATCHER_ID, null, null, 3L, List.of()
        );

        setIfMatchVersion(2L);
        when(matchProposalRepository.findWithLinesById(matchId)).thenReturn(Optional.of(match));
        when(matchProposalRepository.saveAndFlush(any(Match.class))).thenAnswer(inv -> inv.getArgument(0));
        when(matchLifecycleApi.markCancelled(matchId, MATCHER_ID, "Hủy để ghép lại")).thenReturn(cancelledProposal);

        MatchProposalResponse response = manualMatchService.cancelMatch(matchId, new CancelMatchRequest("Hủy để ghép lại"));

        assertThat(response.status()).isEqualTo(MatchStatus.CANCELLED);
        assertThat(response.allocationState()).isEqualTo(AllocationState.RELEASED);
        assertThat(match.getAllocationState()).isEqualTo(AllocationState.RELEASED);
        assertThat(AuditContextHolder.consumeManualBeforeSnapshot()).containsEntry("status", "PROPOSED");

        InOrder order = inOrder(capacityAllocationService, matchLifecycleApi);
        order.verify(capacityAllocationService).release(poLineLow, new BigDecimal("3.0000"), new BigDecimal("300000.0000"));
        order.verify(capacityAllocationService).release(poLineHigh, new BigDecimal("2.0000"), new BigDecimal("200000.0000"));
        order.verify(matchLifecycleApi).markCancelled(matchId, MATCHER_ID, "Hủy để ghép lại");
    }

    @Test
    void shouldRejectRepeatedCancelWithInvalidStateTransitionAndStaleIfMatchWithVersionConflict() {
        UUID matchId = UUID.randomUUID();
        Match alreadyCancelled = new Match(UUID.randomUUID(), MatchSource.MANUAL, null, BigDecimal.ONE, MATCHER_ID);
        ReflectionTestUtils.setField(alreadyCancelled, "id", matchId);
        ReflectionTestUtils.setField(alreadyCancelled, "version", 3L);
        alreadyCancelled.applyTransition(MatchStatus.CANCELLED, MATCHER_ID, "Đã hủy trước đó");

        when(matchProposalRepository.findWithLinesById(matchId)).thenReturn(Optional.of(alreadyCancelled));

        // 1. Lệch If-Match -> 412 VERSION_CONFLICT
        setIfMatchVersion(1L);
        assertThatThrownBy(() -> manualMatchService.cancelMatch(matchId, new CancelMatchRequest("Hủy lại")))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VERSION_CONFLICT));

        // 2. Đúng If-Match nhưng đã CANCELLED (hủy lặp lại) -> 409 INVALID_STATE_TRANSITION, không release lần 2
        setIfMatchVersion(3L);
        assertThatThrownBy(() -> manualMatchService.cancelMatch(matchId, new CancelMatchRequest("Hủy lại")))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));

        verify(capacityAllocationService, never()).release(any(), any(), any());
        verify(matchLifecycleApi, never()).markCancelled(any(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldListMatchesWithCursorPaginationAndThrowNotFoundOnMissingMatch() {
        Match m1 = new Match(UUID.randomUUID(), MatchSource.MANUAL, null, BigDecimal.ONE, MATCHER_ID);
        Match m2 = new Match(UUID.randomUUID(), MatchSource.AUTO, null, new BigDecimal("0.9000"), MATCHER_ID);
        ReflectionTestUtils.setField(m1, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(m1, "createdAt", Instant.parse("2026-12-08T01:00:00Z"));
        ReflectionTestUtils.setField(m1, "version", 0L);
        ReflectionTestUtils.setField(m2, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(m2, "createdAt", Instant.parse("2026-12-08T02:00:00Z"));
        ReflectionTestUtils.setField(m2, "version", 0L);

        when(manualMatchQueryRepository.findBy(any(Specification.class), any())).thenReturn(List.of(m1, m2));

        CursorResponse<MatchProposalResponse> page = manualMatchService.list(MatchStatus.PROPOSED, null, 1, null);
        assertThat(page.getData()).hasSize(1);
        assertThat(page.getData().get(0).id()).isEqualTo(m1.getId());
        assertThat(page.getMeta().hasNext()).isTrue();
        assertThat(page.getMeta().nextCursor()).isNotBlank();

        UUID missingId = UUID.randomUUID();
        when(matchProposalRepository.findWithLinesById(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> manualMatchService.getById(missingId))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void shouldDeclareAuditedAndTransactionalAnnotationsOnCreateAndCancel() throws NoSuchMethodException {
        Method createMethod = ManualMatchService.class.getMethod("createManualMatch", ManualMatchRequest.class);
        Audited createAudited = createMethod.getAnnotation(Audited.class);
        assertThat(createAudited).isNotNull();
        assertThat(createAudited.action()).isEqualTo("CREATE");
        assertThat(createAudited.entityType()).isEqualTo("MATCH");
        assertThat(createMethod.getAnnotation(Transactional.class)).isNotNull();

        Method cancelMethod = ManualMatchService.class.getMethod("cancelMatch", UUID.class, CancelMatchRequest.class);
        Audited cancelAudited = cancelMethod.getAnnotation(Audited.class);
        assertThat(cancelAudited).isNotNull();
        assertThat(cancelAudited.action()).isEqualTo("CANCEL");
        assertThat(cancelAudited.entityType()).isEqualTo("MATCH");
        assertThat(cancelAudited.entityId()).isEqualTo("#matchId");
        assertThat(cancelMethod.getAnnotation(Transactional.class)).isNotNull();
    }

    private static void authenticateAs(UUID userId, Set<Role> roles) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, "matcher_test", roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of())
        );
    }

    private static void setIfMatchVersion(long version) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(IfMatchContext.class.getName() + ".EXPECTED_VERSION", version);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
    }

    private static Invoice buildInvoice(UUID invoiceId, UUID lineId, BigDecimal qty, BigDecimal unitPrice) {
        Invoice invoice = new Invoice(
                UUID.randomUUID(), UUID.randomUUID(), "1C26TAA", "0000100",
                LocalDate.of(2026, 12, 1), CurrencyCode.VND, UUID.randomUUID()
        );
        InvoiceLine line = new InvoiceLine(1, null, "ITEM-01", "Vật tư", qty, unitPrice, new BigDecimal("0.1000"));
        ReflectionTestUtils.setField(line, "id", lineId);
        invoice.addLine(line);
        ReflectionTestUtils.setField(invoice, "id", invoiceId);
        ReflectionTestUtils.setField(invoice, "version", 0L);
        return invoice;
    }

    private static PurchaseOrder buildPurchaseOrder(UUID poId) {
        PurchaseOrder po = new PurchaseOrder(
                "PO-2026-001", UUID.randomUUID(), LocalDate.of(2026, 11, 25),
                com.tmw.backend.purchaseorder.CurrencyCode.VND
        );
        ReflectionTestUtils.setField(po, "id", poId);
        return po;
    }

    private static PurchaseOrderLine buildPoLine(
            PurchaseOrder po, UUID poLineId, int lineNo, BigDecimal orderedQty, BigDecimal unitPrice
    ) {
        PurchaseOrderLine line = new PurchaseOrderLine(lineNo, "ITEM-01", "Vật tư", orderedQty, unitPrice, new BigDecimal("0.1000"));
        ReflectionTestUtils.setField(line, "id", poLineId);
        po.addLine(line);
        return line;
    }
}
