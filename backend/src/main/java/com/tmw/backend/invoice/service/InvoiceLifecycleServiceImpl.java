package com.tmw.backend.invoice.service;

import com.tmw.backend.invoice.dto.InvoiceResponse;
import java.sql.SQLException;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.audit.api.AuditLogPublisher;
import com.tmw.backend.audit.api.AuditSnapshotProvider;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceLifecycleApi;
import com.tmw.backend.invoice.api.InvoiceLifecycleSnapshot;
import com.tmw.backend.invoice.api.InvoiceLineAllocationRequest;
import com.tmw.backend.invoice.api.InvoiceLineSnapshot;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.invoice.repository.InvoiceRepository;

import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PessimisticLockException;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class InvoiceLifecycleServiceImpl implements InvoiceLifecycleApi {

    private final InvoiceRepository invoiceRepository;
    private final InvoiceStateMachine stateMachine;
    private final AuditLogPublisher auditLogPublisher;
    private final AuditSnapshotProvider auditSnapshotProvider;

    @Override
    @Transactional
    public InvoiceLifecycleSnapshot lockForMatching(UUID invoiceId) {
        Invoice invoice = lockInvoiceOrThrow(invoiceId);
        if (invoice.getStatus().isTerminal()) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Không thể đối chiếu hóa đơn đã ở trạng thái kết thúc: " + invoice.getStatus()
            );
        }
        return toSnapshot(invoice);
    }

    @Override
    @Transactional
    public InvoiceLifecycleSnapshot startMatching(UUID invoiceId) {
        Invoice invoice = lockInvoiceOrThrow(invoiceId);
        // EXCEPTION được chạy lại sau khi đã xử lý ngoại lệ; đối chiếu đang hoạt động (nếu có) do MatchRunService chặn
        if (invoice.getStatus() != InvoiceStatus.RECEIVED && invoice.getStatus() != InvoiceStatus.EXCEPTION) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    String.format(
                            "Không thể bắt đầu đối chiếu hóa đơn ở trạng thái %s (yêu cầu RECEIVED hoặc EXCEPTION)",
                            invoice.getStatus()
                    )
            );
        }
        return applyAudited(invoice, "START_MATCHING", stateMachine::markMatching);
    }

    @Override
    @Transactional
    public InvoiceLifecycleSnapshot completeMatching(UUID invoiceId, boolean hasExceptions, String exceptionReason) {
        Invoice invoice = lockInvoiceOrThrow(invoiceId);
        if (invoice.getStatus() != InvoiceStatus.MATCHING) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    String.format(
                            "Chỉ có thể hoàn tất đối chiếu khi hóa đơn đang ở trạng thái MATCHING (hiện tại: %s)",
                            invoice.getStatus()
                    )
            );
        }
        return hasExceptions
                ? applyAudited(invoice, "MARK_EXCEPTION", inv -> stateMachine.markException(inv, exceptionReason))
                : applyAudited(invoice, "MARK_MATCHED", stateMachine::markMatched);
    }

    @Override
    @Transactional
    public List<InvoiceLineSnapshot> reserveMatchedQuantities(
            UUID invoiceId,
            List<InvoiceLineAllocationRequest> allocations
    ) {
        validateAllocations(allocations);
        Invoice invoice = lockInvoiceOrThrow(invoiceId);
        if (invoice.getStatus().isTerminal() || invoice.getStatus() == InvoiceStatus.APPROVED) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Không thể cập nhật số lượng đối chiếu cho hóa đơn ở trạng thái: " + invoice.getStatus()
            );
        }

        Map<UUID, InvoiceLine> linesById = mapLinesById(invoice);
        for (InvoiceLineAllocationRequest item : allocations) {
            InvoiceLine line = linesById.get(item.invoiceLineId());
            if (line == null) {
                throw new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy dòng hóa đơn " + item.invoiceLineId() + " trong hóa đơn " + invoiceId
                );
            }
            line.addMatchedQty(item.qty());
        }

        Invoice saved = invoiceRepository.saveAndFlush(invoice);
        return toLineSnapshots(saved);
    }

    @Override
    @Transactional
    public List<InvoiceLineSnapshot> releaseMatchedQuantities(
            UUID invoiceId,
            List<InvoiceLineAllocationRequest> allocations
    ) {
        validateAllocations(allocations);
        Invoice invoice = lockInvoiceOrThrow(invoiceId);
        if (invoice.getStatus() == InvoiceStatus.POSTED) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Không thể giải phóng số lượng đối chiếu của hóa đơn đã hạch toán (POSTED)"
            );
        }

        Map<UUID, InvoiceLine> linesById = mapLinesById(invoice);
        for (InvoiceLineAllocationRequest item : allocations) {
            InvoiceLine line = linesById.get(item.invoiceLineId());
            if (line == null) {
                throw new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy dòng hóa đơn " + item.invoiceLineId() + " trong hóa đơn " + invoiceId
                );
            }
            line.releaseMatchedQty(item.qty());
        }

        Invoice saved = invoiceRepository.saveAndFlush(invoice);
        return toLineSnapshots(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public List<InvoiceLineSnapshot> getLineSnapshots(UUID invoiceId) {
        if (invoiceId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "invoiceId không được để trống");
        }
        Invoice invoice = invoiceRepository.findWithLinesById(invoiceId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy hóa đơn: " + invoiceId
                ));
        return toLineSnapshots(invoice);
    }

    @Override
    @Transactional
    public InvoiceLifecycleSnapshot markMatching(UUID invoiceId) {
        return executeTransition(invoiceId, "START_MATCHING", stateMachine::markMatching);
    }

    @Override
    @Transactional
    public InvoiceLifecycleSnapshot markMatched(UUID invoiceId) {
        return executeTransition(invoiceId, "MARK_MATCHED", stateMachine::markMatched);
    }

    @Override
    @Transactional
    public InvoiceLifecycleSnapshot markException(UUID invoiceId, String reason) {
        return executeTransition(invoiceId, "MARK_EXCEPTION", invoice -> stateMachine.markException(invoice, reason));
    }

    @Override
    @Transactional
    public InvoiceLifecycleSnapshot markApproved(UUID invoiceId, UUID approverId, String reason) {
        return executeTransition(invoiceId, "APPROVE", invoice -> stateMachine.markApproved(invoice, approverId, reason));
    }

    @Override
    @Transactional
    public InvoiceLifecycleSnapshot markPosted(UUID invoiceId, UUID posterId) {
        return executeTransition(invoiceId, "POST", invoice -> stateMachine.markPosted(invoice, posterId));
    }

    @Override
    @Transactional
    public InvoiceLifecycleSnapshot markRejected(UUID invoiceId, String reason) {
        return executeTransition(invoiceId, "REJECT", invoice -> stateMachine.markRejected(invoice, reason));
    }

    @Override
    @Transactional
    public InvoiceLifecycleSnapshot markVoid(UUID invoiceId, String reason) {
        return executeTransition(invoiceId, "VOID", invoice -> stateMachine.markVoid(invoice, reason));
    }

    @Override
    @Transactional
    public InvoiceLifecycleSnapshot resetToReceived(UUID invoiceId) {
        Invoice invoice = lockInvoiceOrThrow(invoiceId);
        // Nạp danh sách dòng sau khi đã khóa bản ghi Invoice để tránh lỗi LEFT JOIN ... FOR UPDATE trên PostgreSQL
        invoice.getLines().size();

        return applyAudited(invoice, "RESET_TO_RECEIVED", stateMachine::resetToReceived);
    }

    private InvoiceLifecycleSnapshot executeTransition(
            UUID invoiceId, String auditAction, UnaryOperator<Invoice> transitionAction
    ) {
        return applyAudited(lockInvoiceOrThrow(invoiceId), auditAction, transitionAction);
    }

    /** Điểm duy nhất đổi trạng thái hóa đơn trong lớp này, để không lần đổi nào thiếu audit trước/sau. */
    private InvoiceLifecycleSnapshot applyAudited(
            Invoice invoice, String auditAction, UnaryOperator<Invoice> transitionAction
    ) {
        Map<String, Object> before = auditSnapshotProvider.toSnapshotMap(InvoiceResponse.summaryFrom(invoice));
        transitionAction.apply(invoice);
        Invoice saved = invoiceRepository.saveAndFlush(invoice);
        auditLogPublisher.publish(
                "INVOICE",
                auditAction,
                saved.getId(),
                before,
                auditSnapshotProvider.toSnapshotMap(InvoiceResponse.summaryFrom(saved))
        );
        return toSnapshot(saved);
    }

    private Invoice lockInvoiceOrThrow(UUID invoiceId) {
        if (invoiceId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "invoiceId không được để trống");
        }
        try {
            return invoiceRepository.findByIdForUpdateNoWait(invoiceId)
                    .orElseThrow(() -> new BusinessException(
                            ErrorCode.NOT_FOUND,
                            "Không tìm thấy hóa đơn: " + invoiceId
                    ));
        } catch (PessimisticLockingFailureException | LockTimeoutException | PessimisticLockException ex) {
            if (ex instanceof DeadlockLoserDataAccessException || isDeadlockOrSerialization(ex)) {
                throw ex;
            }
            throw new BusinessException(
                    ErrorCode.LOCK_CONFLICT,
                    "Hóa đơn " + invoiceId + " đang được xử lý đối chiếu bởi một tiến trình khác"
            );
        }
    }

    private static boolean isDeadlockOrSerialization(Throwable throwable) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = throwable;
        while (current != null && visited.add(current)) {
            if (current instanceof SQLException sqlEx) {
                String state = sqlEx.getSQLState();
                if ("40P01".equals(state) || "40001".equals(state)) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }
    @Override
    @Transactional
    public InvoiceLifecycleSnapshot abortMatching(UUID invoiceId, String reason) {
        Invoice invoice = lockInvoiceOrThrow(invoiceId);
        if (invoice.getStatus() != InvoiceStatus.MATCHING) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    String.format(
                            "Chỉ có thể hoàn tác phiên đối chiếu khi hóa đơn đang ở MATCHING (hiện tại: %s)",
                            invoice.getStatus()
                    )
            );
        }
        // Chuyển MATCHING -> RECEIVED mà KHÔNG xóa matched_qty đã cam kết trước đó
        return applyAudited(invoice, "ABORT_MATCHING", inv -> {
            stateMachine.transition(inv, InvoiceStatus.RECEIVED, null);
            if (reason != null && !reason.isBlank()) {
                inv.setStatusReason(reason.trim());
            }
            return inv;
        });
    }
    private static void validateAllocations(List<InvoiceLineAllocationRequest> allocations) {
        if (allocations == null || allocations.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Danh sách phân bổ dòng hóa đơn không được để trống");
        }
        for (InvoiceLineAllocationRequest item : allocations) {
            if (item == null || item.invoiceLineId() == null) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "invoiceLineId trong danh sách phân bổ không được để trống");
            }
        }
    }

    private static Map<UUID, InvoiceLine> mapLinesById(Invoice invoice) {
        return invoice.getLines().stream()
                .collect(Collectors.toMap(InvoiceLine::getId, Function.identity()));
    }

    private static List<InvoiceLineSnapshot> toLineSnapshots(Invoice invoice) {
        return invoice.getLines().stream()
                .sorted(Comparator.comparing(InvoiceLine::getLineNo))
                .map(line -> new InvoiceLineSnapshot(
                        line.getId(),
                        line.getLineNo(),
                        line.getItemCode(),
                        line.getQty(),
                        line.getMatchedQty(),
                        line.getUnmatchedQty()
                ))
                .toList();
    }

    private static InvoiceLifecycleSnapshot toSnapshot(Invoice invoice) {
        return new InvoiceLifecycleSnapshot(
                invoice.getId(),
                invoice.getStatus(),
                invoice.getVersion(),
                invoice.getApprovedBy(),
                invoice.getPostedBy(),
                invoice.getStatusReason()
        );
    }
}