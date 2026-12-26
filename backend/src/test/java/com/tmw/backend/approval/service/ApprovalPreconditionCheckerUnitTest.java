package com.tmw.backend.approval.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceApi;
import com.tmw.backend.invoice.api.InvoiceInfo;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionQueryApi;
import com.tmw.backend.matching.api.AllocationState;
import com.tmw.backend.matching.api.MatchLifecycleApi;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.matching.api.MatchSource;
import com.tmw.backend.matching.api.MatchStatus;

@ExtendWith(MockitoExtension.class)
class ApprovalPreconditionCheckerUnitTest {

    @Mock
    private MatchLifecycleApi matchLifecycleApi;
    @Mock
    private InvoiceApi invoiceApi;
    @Mock
    private MatchExceptionQueryApi matchExceptionQueryApi;

    private ApprovalPreconditionChecker checker;

    @BeforeEach
    void setUp() {
        checker = new ApprovalPreconditionChecker(matchLifecycleApi, invoiceApi, matchExceptionQueryApi);
    }

    @Test
    void shouldPassWhenMatchIsProposedInvoiceIsMatchedAndNoOpenExceptionExists() {
        UUID matchId = UUID.randomUUID();
        UUID invoiceId = UUID.randomUUID();
        MatchProposal proposal = sampleProposal(matchId, invoiceId, MatchStatus.PROPOSED);
        InvoiceInfo invoice = sampleInvoice(invoiceId, InvoiceStatus.MATCHED);

        when(matchLifecycleApi.getMatch(matchId)).thenReturn(proposal);
        when(invoiceApi.findById(invoiceId)).thenReturn(Optional.of(invoice));
        when(matchExceptionQueryApi.findTypesByInvoiceIdAndStatus(invoiceId, ExceptionStatus.OPEN))
                .thenReturn(List.of());

        assertThatCode(() -> checker.assertCanApprove(matchId)).doesNotThrowAnyException();
    }

    @Test
    void shouldBlockApprovalWhenOpenMatchExceptionExists() {
        UUID matchId = UUID.randomUUID();
        UUID invoiceId = UUID.randomUUID();
        MatchProposal proposal = sampleProposal(matchId, invoiceId, MatchStatus.PROPOSED);
        InvoiceInfo invoice = sampleInvoice(invoiceId, InvoiceStatus.EXCEPTION);

        when(invoiceApi.findById(invoiceId)).thenReturn(Optional.of(invoice));
        when(matchExceptionQueryApi.findTypesByInvoiceIdAndStatus(invoiceId, ExceptionStatus.OPEN))
                .thenReturn(List.of(ExceptionType.PRICE_VARIANCE));

        assertThatThrownBy(() -> checker.assertCanApprove(proposal))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
                    assertThat(ex.getMessage()).contains("PRICE_VARIANCE");
                });
    }

    @Test
    void shouldBlockApprovalWhenInvoiceIsNotFullyMatched() {
        UUID invoiceId = UUID.randomUUID();
        MatchProposal proposal = sampleProposal(UUID.randomUUID(), invoiceId, MatchStatus.PROPOSED);
        InvoiceInfo invoice = sampleInvoice(invoiceId, InvoiceStatus.MATCHED);

        when(invoiceApi.findById(invoiceId)).thenReturn(Optional.of(invoice));
        when(matchExceptionQueryApi.findTypesByInvoiceIdAndStatus(invoiceId, ExceptionStatus.OPEN))
                .thenReturn(List.of());
        doThrow(new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "dòng 1 còn 90"))
                .when(invoiceApi).assertFullyMatched(invoiceId);

        assertThatThrownBy(() -> checker.assertCanApprove(proposal))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
    }

    @ParameterizedTest
    @EnumSource(value = MatchStatus.class, names = {"APPROVED", "POSTED", "REJECTED", "CANCELLED"})
    void shouldBlockApprovalWhenMatchIsNotProposed(MatchStatus invalidMatchStatus) {
        MatchProposal proposal = sampleProposal(UUID.randomUUID(), UUID.randomUUID(), invalidMatchStatus);

        assertThatThrownBy(() -> checker.assertCanApprove(proposal))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
    }

    @ParameterizedTest
    @EnumSource(value = InvoiceStatus.class, names = {"RECEIVED", "MATCHING", "APPROVED", "POSTED", "REJECTED", "VOID"})
    void shouldBlockApprovalWhenInvoiceCannotTransitionToApproved(InvoiceStatus invalidInvoiceStatus) {
        UUID invoiceId = UUID.randomUUID();
        MatchProposal proposal = sampleProposal(UUID.randomUUID(), invoiceId, MatchStatus.PROPOSED);
        InvoiceInfo invoice = sampleInvoice(invoiceId, invalidInvoiceStatus);

        when(invoiceApi.findById(invoiceId)).thenReturn(Optional.of(invoice));

        assertThatThrownBy(() -> checker.assertCanApprove(proposal))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
    }

    @Test
    void shouldThrowNotFoundWhenInvoiceMissing() {
        UUID invoiceId = UUID.randomUUID();
        MatchProposal proposal = sampleProposal(UUID.randomUUID(), invoiceId, MatchStatus.PROPOSED);

        when(invoiceApi.findById(invoiceId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> checker.assertCanApprove(proposal))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    private static MatchProposal sampleProposal(UUID matchId, UUID invoiceId, MatchStatus status) {
        return new MatchProposal(
                matchId, invoiceId, status, MatchSource.MANUAL, AllocationState.RESERVED,
                BigDecimal.ONE, null, false, null, UUID.randomUUID(), null, null, 0L, List.of()
        );
    }

    private static InvoiceInfo sampleInvoice(UUID invoiceId, InvoiceStatus status) {
        return new InvoiceInfo(
                invoiceId, UUID.randomUUID(), "1C26TAA", "0000200", status, UUID.randomUUID()
        );
    }
}