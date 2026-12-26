package com.tmw.backend.matching.service;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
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
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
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

import com.tmw.backend.allocation.api.AllocationLineRequest;
import com.tmw.backend.allocation.api.BatchReservationResult;
import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.allocation.api.CapacitySnapshot;
import com.tmw.backend.allocation.api.LineReservationResult;
import com.tmw.backend.allocation.api.ReleaseResult;
import com.tmw.backend.audit.api.AuditContextHolder;
import com.tmw.backend.audit.api.Audited;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.common.etag.IfMatchContext;
import com.tmw.backend.common.pagination.CursorResponse;
import com.tmw.backend.goodsreceipt.api.GoodsReceiptApi;
import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.identity.domain.Role;
import com.tmw.backend.invoice.api.InvoiceApi;
import com.tmw.backend.invoice.api.InvoiceInfo;
import com.tmw.backend.invoice.api.InvoiceLifecycleApi;
import com.tmw.backend.invoice.api.InvoiceLifecycleSnapshot;
import com.tmw.backend.invoice.api.InvoiceLineAllocationRequest;
import com.tmw.backend.invoice.api.InvoiceLineInfo;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.masterdata.api.TaxCheckApi;
import com.tmw.backend.masterdata.api.ToleranceEvaluation;
import com.tmw.backend.masterdata.api.ToleranceEvaluationApi;
import com.tmw.backend.masterdata.api.TolerancePolicyApi;
import com.tmw.backend.masterdata.api.TolerancePolicyInfo;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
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
import com.tmw.backend.matching.variance.ToleranceExceptionEvaluator;
import com.tmw.backend.matching.variance.VarianceCalculator;
import com.tmw.backend.purchaseorder.api.PurchaseOrderApi;
import com.tmw.backend.purchaseorder.api.PurchaseOrderLineInfo;
@ExtendWith(MockitoExtension.class)
class ManualMatchServiceUnitTest {

    private static final UUID MATCHER_ID = UUID.fromString("00000000-0000-0000-0000-000000000010");
    private static final UUID POLICY_ID = UUID.fromString("00000000-0000-0000-0000-000000000999");

    @Mock
    private MatchProposalRepository matchProposalRepository;
    @Mock
    private ManualMatchQueryRepository manualMatchQueryRepository;
    @Mock
    private InvoiceApi invoiceApi;
    @Mock
    private InvoiceLifecycleApi invoiceLifecycleApi;
    @Mock
    private PurchaseOrderApi purchaseOrderApi;
    @Mock
    private GoodsReceiptApi goodsReceiptApi;
    @Mock
    private CapacityAllocationService capacityAllocationService;
    @Mock
    private MatchLifecycleApi matchLifecycleApi;
    @Mock
    private ToleranceEvaluationApi toleranceEvaluationApi;
    @Mock
    private TolerancePolicyApi tolerancePolicyApi;
    @Mock
    private ToleranceExceptionEvaluator toleranceExceptionEvaluator;
    @Mock
    private TaxCheckApi taxCheckApi;
    @Mock
    private ExceptionFactoryService exceptionFactoryService;

    private ManualMatchService manualMatchService;

    @BeforeEach
    void setUp() {
        manualMatchService = new ManualMatchService(
                matchProposalRepository,
                manualMatchQueryRepository,
                invoiceApi,
                invoiceLifecycleApi,
                purchaseOrderApi,
                goodsReceiptApi,
                capacityAllocationService,
                matchLifecycleApi,
                new VarianceCalculator(),
                toleranceEvaluationApi,
                tolerancePolicyApi,
                toleranceExceptionEvaluator,
                taxCheckApi,
                exceptionFactoryService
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

        InvoiceInfo invoice = buildInvoiceInfo(invoiceId, new BigDecimal("100000.0000"), new BigDecimal("1100000.0000"), "0301234567");
        InvoiceLineInfo invLine = buildInvoiceLineInfo(invLineId, 1, new BigDecimal("10.0000"), new BigDecimal("100000.0000"));
        PurchaseOrderLineInfo lineLow = buildPoLineInfo(poId, poLineLow, new BigDecimal("10.0000"), new BigDecimal("100000.0000"));
        PurchaseOrderLineInfo lineHigh = buildPoLineInfo(poId, poLineHigh, new BigDecimal("10.0000"), new BigDecimal("100000.0000"));

        ToleranceEvaluation withinEval = new ToleranceEvaluation(POLICY_ID, "Default", 4, true, true, true, true, true);

        when(invoiceApi.findById(invoiceId)).thenReturn(Optional.of(invoice));
        when(invoiceLifecycleApi.lockForMatching(invoiceId))
        .thenReturn(new InvoiceLifecycleSnapshot(invoiceId, InvoiceStatus.RECEIVED, 0L, null, null, null));
        when(matchProposalRepository.existsByInvoiceIdAndStatusIn(eq(invoiceId), any())).thenReturn(false);
        when(invoiceApi.findLinesByInvoiceId(invoiceId)).thenReturn(List.of(invLine));
        when(purchaseOrderApi.findLinesByIds(any())).thenReturn(List.of(lineHigh, lineLow));
        when(toleranceEvaluationApi.evaluate(any(), isNull(), any(), any(), any(), any(), anyBoolean())).thenReturn(withinEval);
        when(capacityAllocationService.reserveBatch(anyList())).thenReturn(new BatchReservationResult(List.of(
                LineReservationResult.reserved(poLineLow, new BigDecimal("6.0000"), new BigDecimal("600000.0000"), false, null),
                LineReservationResult.reserved(poLineHigh, new BigDecimal("4.0000"), new BigDecimal("400000.0000"), false, null)
        )));
        when(matchProposalRepository.saveAndFlush(any(Match.class))).thenAnswer(inv -> {
            Match m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(m, "version", 0L);
            return m;
        });
        when(matchProposalRepository.findWithLinesById(any(UUID.class))).thenReturn(Optional.empty());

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

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AllocationLineRequest>> captor = ArgumentCaptor.forClass(List.class);
        verify(capacityAllocationService).reserveBatch(captor.capture());
        assertThat(captor.getValue()).extracting(AllocationLineRequest::poLineId)
                .containsExactly(poLineLow, poLineHigh);
        verify(invoiceLifecycleApi).reserveMatchedQuantities(
                invoiceId,
                List.of(new InvoiceLineAllocationRequest(invLineId, new BigDecimal("10.0000")))
        );
        verify(taxCheckApi).checkAndRecord(eq(invoiceId), eq(response.id()), eq(invoice.supplierId()), eq("0301234567"), anyList());
        verify(toleranceExceptionEvaluator, never()).recordFromEvaluation(any(), any(), any(), any(), anyBoolean());
        verify(matchLifecycleApi).markProposed(response.id());
    }

    @Test
    void shouldRecordToleranceExceptionsAndUseVatOnlyCheckWhenInvoiceTaxCodeIsNull() {
        UUID invoiceId = UUID.randomUUID();
        UUID invLineId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID poLineId = UUID.randomUUID();

        InvoiceInfo invoice = buildInvoiceInfo(invoiceId, new BigDecimal("100000.0000"), new BigDecimal("1100000.0000"), null);
        InvoiceLineInfo invLine = buildInvoiceLineInfo(invLineId, 1, new BigDecimal("10.0000"), new BigDecimal("105000.0000"));
        PurchaseOrderLineInfo poLine = buildPoLineInfo(poId, poLineId, new BigDecimal("10.0000"), new BigDecimal("100000.0000"));

        ToleranceEvaluation failedEval = new ToleranceEvaluation(POLICY_ID, "Strict", 1, true, false, false, false, false);
        TolerancePolicyInfo policyInfo = new TolerancePolicyInfo(POLICY_ID, true, new BigDecimal("1.0000"), new BigDecimal("0.5000"), new BigDecimal("5000.0000"));

        when(invoiceApi.findById(invoiceId)).thenReturn(Optional.of(invoice));
        when(invoiceLifecycleApi.lockForMatching(invoiceId))
        .thenReturn(new InvoiceLifecycleSnapshot(invoiceId, InvoiceStatus.RECEIVED, 0L, null, null, null));
        when(matchProposalRepository.existsByInvoiceIdAndStatusIn(eq(invoiceId), any())).thenReturn(false);
        when(invoiceApi.findLinesByInvoiceId(invoiceId)).thenReturn(List.of(invLine));
        when(purchaseOrderApi.findLinesByIds(any())).thenReturn(List.of(poLine));
        when(toleranceEvaluationApi.evaluate(any(), isNull(), any(), any(), any(), any(), eq(false))).thenReturn(failedEval);
        when(tolerancePolicyApi.findInfoById(POLICY_ID)).thenReturn(Optional.of(policyInfo));
        when(capacityAllocationService.reserveBatch(anyList())).thenReturn(new BatchReservationResult(List.of(
                LineReservationResult.reserved(poLineId, new BigDecimal("10.0000"), new BigDecimal("1000000.0000"), false, null)
        )));
        when(matchProposalRepository.saveAndFlush(any(Match.class))).thenAnswer(inv -> {
            Match m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(m, "version", 0L);
            return m;
        });
        when(matchProposalRepository.findWithLinesById(any(UUID.class))).thenReturn(Optional.empty());

        MatchProposalResponse response = manualMatchService.createManualMatch(new ManualMatchRequest(
                invoiceId,
                List.of(new ManualAllocationLineRequest(invLineId, poLineId, null, new BigDecimal("10.0000"), null)),
                false
        ));

        verify(toleranceExceptionEvaluator).recordFromEvaluation(any(), any(), eq(failedEval), eq(policyInfo), eq(true));
        verify(taxCheckApi).checkVatRatesAndRecord(eq(invoiceId), eq(response.id()), anyList());
        verify(taxCheckApi, never()).checkAndRecord(any(), any(), any(), any(), anyList());
    }

    @Test
    void shouldThrow409AllocationCapacityExceededWithCapacitySnapshotWhenOverCapacity() {
        UUID invoiceId = UUID.randomUUID();
        UUID invLineId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID poLineId = UUID.randomUUID();

        InvoiceInfo invoice = buildInvoiceInfo(invoiceId, new BigDecimal("100000.0000"), new BigDecimal("1100000.0000"), "0301234567");
        InvoiceLineInfo invLine = buildInvoiceLineInfo(invLineId, 1, new BigDecimal("10.0000"), new BigDecimal("100000.0000"));
        PurchaseOrderLineInfo poLine = buildPoLineInfo(poId, poLineId, new BigDecimal("5.0000"), new BigDecimal("100000.0000"));

        CapacitySnapshot snapshot = new CapacitySnapshot(
                poLineId,
                new BigDecimal("5.0000"), BigDecimal.ZERO, new BigDecimal("3.0000"),
                new BigDecimal("5.0000"), new BigDecimal("2.0000"),
                new BigDecimal("500000.0000"), BigDecimal.ZERO, new BigDecimal("300000.0000"),
                new BigDecimal("500000.0000"), new BigDecimal("200000.0000")
        );

        ToleranceEvaluation withinEval = new ToleranceEvaluation(POLICY_ID, "Default", 4, true, true, true, true, true);

        when(invoiceApi.findById(invoiceId)).thenReturn(Optional.of(invoice));
        when(invoiceLifecycleApi.lockForMatching(invoiceId))
        .thenReturn(new InvoiceLifecycleSnapshot(invoiceId, InvoiceStatus.RECEIVED, 0L, null, null, null));
        when(matchProposalRepository.existsByInvoiceIdAndStatusIn(eq(invoiceId), any())).thenReturn(false);
        when(invoiceApi.findLinesByInvoiceId(invoiceId)).thenReturn(List.of(invLine));
        when(purchaseOrderApi.findLinesByIds(any())).thenReturn(List.of(poLine));
        when(toleranceEvaluationApi.evaluate(any(), isNull(), any(), any(), any(), any(), anyBoolean())).thenReturn(withinEval);
        when(capacityAllocationService.reserveBatch(anyList())).thenReturn(new BatchReservationResult(List.of(
                LineReservationResult.exceeded(
                        poLineId,
                        new BigDecimal("5.0000"),
                        new BigDecimal("500000.0000"),
                        false,
                        snapshot,
                        "Vượt hạn mức PO line " + poLineId
                )
        )));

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

        verify(invoiceLifecycleApi, never()).reserveMatchedQuantities(any(), anyList());
        verify(matchProposalRepository, never()).saveAndFlush(any(Match.class));
        verify(toleranceExceptionEvaluator, never()).recordFromEvaluation(any(), any(), any(), any(), anyBoolean());
        verify(taxCheckApi, never()).checkAndRecord(any(), any(), any(), any(), anyList());
        verify(matchLifecycleApi, never()).markProposed(any());
    }

    @Test
    void shouldCancelMatchReleaseReservedCapacityInOrderAndResetInvoice() {
        UUID matchId = UUID.randomUUID();
        UUID invoiceId = UUID.randomUUID();
        UUID poLineLow = UUID.fromString("00000000-0000-0000-0000-000000000100");
        UUID poLineHigh = UUID.fromString("00000000-0000-0000-0000-000000000200");
        UUID matchLineLowId = UUID.randomUUID();
        UUID matchLineHighId = UUID.randomUUID();

        Match match = new Match(invoiceId, MatchSource.MANUAL, null, BigDecimal.ONE, MATCHER_ID);
        ReflectionTestUtils.setField(match, "id", matchId);
        ReflectionTestUtils.setField(match, "version", 2L);

        MatchLine lineHigh = new MatchLine(UUID.randomUUID(), UUID.randomUUID(), poLineHigh, null, MatchType.TWO_WAY,
                new BigDecimal("2.0000"), new BigDecimal("100000.0000"), new BigDecimal("100000.0000"));
        MatchLine lineLow = new MatchLine(UUID.randomUUID(), UUID.randomUUID(), poLineLow, null, MatchType.TWO_WAY,
                new BigDecimal("3.0000"), new BigDecimal("100000.0000"), new BigDecimal("100000.0000"));
        ReflectionTestUtils.setField(lineHigh, "id", matchLineHighId);
        ReflectionTestUtils.setField(lineLow, "id", matchLineLowId);
        match.addLine(lineHigh);
        match.addLine(lineLow);
        match.markReserved();

        MatchProposal cancelledProposal = new MatchProposal(
                matchId, invoiceId, MatchStatus.CANCELLED, MatchSource.MANUAL, AllocationState.RELEASED,
                BigDecimal.ONE, null, false, "Hủy để ghép lại", MATCHER_ID, null, null, 3L, List.of()
        );

        setIfMatchVersion(2L);
        when(matchProposalRepository.findWithLinesById(matchId)).thenReturn(Optional.of(match));
        when(capacityAllocationService.releaseForMatchLine(matchLineLowId)).thenReturn(
                ReleaseResult.released(matchLineLowId, poLineLow, "RESERVED",
                        new BigDecimal("3.0000"), new BigDecimal("300000.0000"), null)
        );
        when(capacityAllocationService.releaseForMatchLine(matchLineHighId)).thenReturn(
                ReleaseResult.released(matchLineHighId, poLineHigh, "RESERVED",
                        new BigDecimal("2.0000"), new BigDecimal("200000.0000"), null)
        );
        when(matchProposalRepository.saveAndFlush(any(Match.class))).thenAnswer(inv -> inv.getArgument(0));
        when(matchLifecycleApi.markCancelled(matchId, MATCHER_ID, "Hủy để ghép lại")).thenReturn(cancelledProposal);

        MatchProposalResponse response = manualMatchService.cancelMatch(matchId, new CancelMatchRequest("Hủy để ghép lại"));

        assertThat(response.status()).isEqualTo(MatchStatus.CANCELLED);
        assertThat(response.allocationState()).isEqualTo(AllocationState.RELEASED);
        assertThat(match.getAllocationState()).isEqualTo(AllocationState.RELEASED);
        assertThat(AuditContextHolder.consumeManualBeforeSnapshot()).containsEntry("status", "PROPOSED");

        InOrder order = inOrder(capacityAllocationService, matchLifecycleApi);
        order.verify(capacityAllocationService).releaseForMatchLine(matchLineLowId);
        order.verify(capacityAllocationService).releaseForMatchLine(matchLineHighId);
        order.verify(matchLifecycleApi).markCancelled(matchId, MATCHER_ID, "Hủy để ghép lại");
        verify(capacityAllocationService, never()).release(any(), any(), any());
    }

    @Test
    void shouldRejectRepeatedCancelWithInvalidStateTransitionAndStaleIfMatchWithVersionConflict() {
        UUID matchId = UUID.randomUUID();
        Match alreadyCancelled = new Match(UUID.randomUUID(), MatchSource.MANUAL, null, BigDecimal.ONE, MATCHER_ID);
        ReflectionTestUtils.setField(alreadyCancelled, "id", matchId);
        ReflectionTestUtils.setField(alreadyCancelled, "version", 3L);
        alreadyCancelled.applyTransition(MatchStatus.CANCELLED, MATCHER_ID, "Đã hủy trước đó");

        when(matchProposalRepository.findWithLinesById(matchId)).thenReturn(Optional.of(alreadyCancelled));

        setIfMatchVersion(1L);
        assertThatThrownBy(() -> manualMatchService.cancelMatch(matchId, new CancelMatchRequest("Hủy lại")))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VERSION_CONFLICT));

        setIfMatchVersion(3L);
        assertThatThrownBy(() -> manualMatchService.cancelMatch(matchId, new CancelMatchRequest("Hủy lại")))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));

        verify(capacityAllocationService, never()).releaseForMatchLine(any());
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
        @Test
    void shouldCompleteCancelIdempotentlyWhenLineWasAlreadyReleased() {
        UUID matchId = UUID.randomUUID();
        UUID invoiceId = UUID.randomUUID();
        UUID poLineId = UUID.randomUUID();
        UUID matchLineId = UUID.randomUUID();

        Match match = new Match(invoiceId, MatchSource.MANUAL, null, BigDecimal.ONE, MATCHER_ID);
        ReflectionTestUtils.setField(match, "id", matchId);
        ReflectionTestUtils.setField(match, "version", 1L);
        MatchLine line = new MatchLine(UUID.randomUUID(), UUID.randomUUID(), poLineId, null, MatchType.TWO_WAY,
                new BigDecimal("3.0000"), new BigDecimal("100000.0000"), new BigDecimal("100000.0000"));
        ReflectionTestUtils.setField(line, "id", matchLineId);
        match.addLine(line);
        match.markReserved();

        MatchProposal cancelledProposal = new MatchProposal(
                matchId, invoiceId, MatchStatus.CANCELLED, MatchSource.MANUAL, AllocationState.RELEASED,
                BigDecimal.ONE, null, false, "Hủy lặp an toàn", MATCHER_ID, null, null, 2L, List.of()
        );

        setIfMatchVersion(1L);
        when(matchProposalRepository.findWithLinesById(matchId)).thenReturn(Optional.of(match));
        when(capacityAllocationService.releaseForMatchLine(matchLineId))
                .thenReturn(ReleaseResult.skipped(matchLineId, poLineId, "RELEASED", null));
        when(matchProposalRepository.saveAndFlush(any(Match.class))).thenAnswer(inv -> inv.getArgument(0));
        when(matchLifecycleApi.markCancelled(matchId, MATCHER_ID, "Hủy lặp an toàn")).thenReturn(cancelledProposal);

        MatchProposalResponse response = manualMatchService.cancelMatch(matchId, new CancelMatchRequest("Hủy lặp an toàn"));

        assertThat(response.status()).isEqualTo(MatchStatus.CANCELLED);
        assertThat(response.allocationState()).isEqualTo(AllocationState.RELEASED);
        verify(matchLifecycleApi).markCancelled(matchId, MATCHER_ID, "Hủy lặp an toàn");
    }

    @Test
    void shouldRejectCancelWhenMatchLineAlreadyAllocatedInDb() {
        UUID matchId = UUID.randomUUID();
        UUID poLineId = UUID.randomUUID();
        UUID matchLineId = UUID.randomUUID();

        Match match = new Match(UUID.randomUUID(), MatchSource.MANUAL, null, BigDecimal.ONE, MATCHER_ID);
        ReflectionTestUtils.setField(match, "id", matchId);
        ReflectionTestUtils.setField(match, "version", 1L);
        MatchLine line = new MatchLine(UUID.randomUUID(), UUID.randomUUID(), poLineId, null, MatchType.TWO_WAY,
                new BigDecimal("3.0000"), new BigDecimal("100000.0000"), new BigDecimal("100000.0000"));
        ReflectionTestUtils.setField(line, "id", matchLineId);
        match.addLine(line);
        match.markReserved();

        setIfMatchVersion(1L);
        when(matchProposalRepository.findWithLinesById(matchId)).thenReturn(Optional.of(match));
        when(capacityAllocationService.releaseForMatchLine(matchLineId))
                .thenReturn(ReleaseResult.skipped(matchLineId, poLineId, "ALLOCATED", null));

        assertThatThrownBy(() -> manualMatchService.cancelMatch(matchId, new CancelMatchRequest("Hủy nhầm")))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));

        verify(matchProposalRepository, never()).saveAndFlush(any(Match.class));
        verify(matchLifecycleApi, never()).markCancelled(any(), any(), any());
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

    private static InvoiceInfo buildInvoiceInfo(
            UUID invoiceId, BigDecimal vatAmount, BigDecimal total, String supplierTaxCode
    ) {
        return new InvoiceInfo(
                invoiceId,
                UUID.randomUUID(),
                "1C26TAA",
                "0000100",
                InvoiceStatus.RECEIVED,
                UUID.randomUUID(),
                CurrencyCode.VND,
                vatAmount,
                total,
                supplierTaxCode
        );
    }

    private static InvoiceLineInfo buildInvoiceLineInfo(
            UUID lineId, int lineNo, BigDecimal unmatchedQty, BigDecimal unitPrice
    ) {
        return new InvoiceLineInfo(lineId, lineNo, "ITEM-01", unitPrice, unmatchedQty, new BigDecimal("0.1000"));
    }

    private static PurchaseOrderLineInfo buildPoLineInfo(
            UUID poId, UUID poLineId, BigDecimal orderedQty, BigDecimal unitPrice
    ) {
        return new PurchaseOrderLineInfo(poLineId, poId, unitPrice, orderedQty, CurrencyCode.VND.name(), new BigDecimal("0.1000"));
    }
}