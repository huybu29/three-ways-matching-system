package com.tmw.backend.invoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.mockito.ArgumentMatchers.any;
import org.mockito.Mock;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.test.util.ReflectionTestUtils;

import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceLifecycleSnapshot;
import com.tmw.backend.invoice.api.InvoiceLineAllocationRequest;
import com.tmw.backend.invoice.api.InvoiceLineSnapshot;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.invoice.service.InvoiceLifecycleServiceImpl;
import com.tmw.backend.invoice.service.InvoiceStateMachine;

@ExtendWith(MockitoExtension.class)
class InvoiceLifecycleServiceUnitTest {

    @Mock
    private InvoiceRepository invoiceRepository;

    private InvoiceLifecycleServiceImpl lifecycleService;

    @BeforeEach
    void setUp() {
        lifecycleService = new InvoiceLifecycleServiceImpl(
                invoiceRepository,
                new InvoiceStateMachine(),
                org.mockito.Mockito.mock(com.tmw.backend.audit.api.AuditLogPublisher.class),
                org.mockito.Mockito.mock(com.tmw.backend.audit.api.AuditSnapshotProvider.class)
        );
    }

    @Test
    @DisplayName("startMatching & completeMatching: chuyển RECEIVED -> MATCHING -> MATCHED / EXCEPTION")
    void startAndCompleteMatching_transitionsProperly() {
        UUID invoiceId = UUID.randomUUID();
        Invoice invoice = buildSampleInvoice(invoiceId, UUID.randomUUID());

        when(invoiceRepository.findByIdForUpdateNoWait(invoiceId)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));

        InvoiceLifecycleSnapshot matchingSnap = lifecycleService.startMatching(invoiceId);
        assertThat(matchingSnap.status()).isEqualTo(InvoiceStatus.MATCHING);

        // Gọi startMatching lần nữa khi đang MATCHING -> 409 INVALID_STATE_TRANSITION
        assertThatThrownBy(() -> lifecycleService.startMatching(invoiceId))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);

        InvoiceLifecycleSnapshot matchedSnap = lifecycleService.completeMatching(invoiceId, false, null);
        assertThat(matchedSnap.status()).isEqualTo(InvoiceStatus.MATCHED);
    }

    @Test
    @DisplayName("lockForMatching / startMatching: xung đột khóa FOR UPDATE NOWAIT trả 409 INVALID_STATE_TRANSITION")
    void lockConflict_throws409InvalidStateTransition() {
        UUID invoiceId = UUID.randomUUID();
        when(invoiceRepository.findByIdForUpdateNoWait(invoiceId))
                .thenThrow(new CannotAcquireLockException("could not obtain lock on row in relation invoice"));

        assertThatThrownBy(() -> lifecycleService.startMatching(invoiceId))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.LOCK_CONFLICT);
    }

    @Test
    @DisplayName("reserveMatchedQuantities & releaseMatchedQuantities: kiểm tra biên 0 <= matched_qty <= qty")
    void reserveAndReleaseMatchedQuantities_enforcesBounds() {
        UUID invoiceId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        Invoice invoice = buildSampleInvoice(invoiceId, lineId);

        when(invoiceRepository.findByIdForUpdateNoWait(invoiceId)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));

        // Giữ chỗ 6/10
        List<InvoiceLineSnapshot> afterReserve = lifecycleService.reserveMatchedQuantities(
                invoiceId,
                List.of(new InvoiceLineAllocationRequest(lineId, new BigDecimal("6.0000")))
        );
        assertThat(afterReserve).hasSize(1);
        assertThat(afterReserve.get(0).matchedQty()).isEqualByComparingTo("6.0000");
        assertThat(afterReserve.get(0).unmatchedQty()).isEqualByComparingTo("4.0000");

        // Giữ chỗ thêm 5/10 (tổng 11 > 10) -> lỗi 422 VALIDATION_ERROR
        assertThatThrownBy(() -> lifecycleService.reserveMatchedQuantities(
                invoiceId,
                List.of(new InvoiceLineAllocationRequest(lineId, new BigDecimal("5.0000")))
        ))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        // Giải phóng 4/6 -> còn 2
        List<InvoiceLineSnapshot> afterRelease = lifecycleService.releaseMatchedQuantities(
                invoiceId,
                List.of(new InvoiceLineAllocationRequest(lineId, new BigDecimal("4.0000")))
        );
        assertThat(afterRelease.get(0).matchedQty()).isEqualByComparingTo("2.0000");
    }

    private Invoice buildSampleInvoice(UUID invoiceId, UUID lineId) {
        Invoice invoice = new Invoice(
                UUID.randomUUID(),
                null,
                "1C26TAA",
                "000999",
                LocalDate.of(2026, 11, 20),
                CurrencyCode.VND,
                UUID.randomUUID()
        );
        ReflectionTestUtils.setField(invoice, "id", invoiceId);
        ReflectionTestUtils.setField(invoice, "version", 0L);

        InvoiceLine line = new InvoiceLine(
                1,
                null,
                "ITEM-01",
                "Hàng test",
                new BigDecimal("10.0000"),
                new BigDecimal("100000.0000"),
                new BigDecimal("0.1000")
        );
        ReflectionTestUtils.setField(line, "id", lineId);
        invoice.addLine(line);
        return invoice;
    }
    @Test
    @DisplayName("Deadlock (40P01) không bị nuốt thành LOCK_CONFLICT mà phải ném tiếp cho GlobalExceptionHandler")
    void deadlock_isPropagatedWithoutWrapping() {
        UUID invoiceId = UUID.randomUUID();
        when(invoiceRepository.findByIdForUpdateNoWait(invoiceId))
                .thenThrow(new org.springframework.dao.DeadlockLoserDataAccessException(
                        "deadlock detected",
                        new java.sql.SQLException("deadlock detected", "40P01")
                ));

        assertThatThrownBy(() -> lifecycleService.startMatching(invoiceId))
                .isInstanceOf(org.springframework.dao.DeadlockLoserDataAccessException.class);
    }

    @Test
    @DisplayName("abortMatching: chỉ khôi phục MATCHING -> RECEIVED và giữ nguyên matched_qty đã có")
    void abortMatching_restoresReceivedWithoutWipingMatchedQty() {
        UUID invoiceId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        Invoice invoice = buildSampleInvoice(invoiceId, lineId);

        when(invoiceRepository.findByIdForUpdateNoWait(invoiceId)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.saveAndFlush(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));

        lifecycleService.reserveMatchedQuantities(
                invoiceId,
                List.of(new InvoiceLineAllocationRequest(lineId, new BigDecimal("4.0000")))
        );
        lifecycleService.startMatching(invoiceId);

        InvoiceLifecycleSnapshot aborted = lifecycleService.abortMatching(invoiceId, "BE-5 crash mid-run");
        assertThat(aborted.status()).isEqualTo(InvoiceStatus.RECEIVED);
        assertThat(aborted.statusReason()).isEqualTo("BE-5 crash mid-run");
        assertThat(invoice.getLines().get(0).getMatchedQty()).isEqualByComparingTo("4.0000");

        // Không cho phép reserveMatchedQuantities khi đã APPROVED
        lifecycleService.startMatching(invoiceId);
        lifecycleService.completeMatching(invoiceId, false, null);
        lifecycleService.markApproved(invoiceId, UUID.randomUUID(), "OK");
        assertThatThrownBy(() -> lifecycleService.reserveMatchedQuantities(
                invoiceId,
                List.of(new InvoiceLineAllocationRequest(lineId, BigDecimal.ONE))
        ))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }
}