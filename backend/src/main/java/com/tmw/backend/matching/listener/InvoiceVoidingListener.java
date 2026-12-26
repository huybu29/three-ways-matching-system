package com.tmw.backend.matching.listener;

import java.util.Optional;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.invoice.api.InvoiceVoidingEvent;
import com.tmw.backend.matching.api.MatchLifecycleApi;
import com.tmw.backend.matching.api.MatchProposal;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;

/**
 * Hủy hóa đơn thì đối chiếu đang hoạt động (PROPOSED/APPROVED) cũng phải bị hủy và hoàn hạn mức đã giữ,
 * nếu không phần giữ chỗ trên dòng PO sẽ bị kẹt vĩnh viễn.
 */
@Component
@RequiredArgsConstructor
public class InvoiceVoidingListener {

    private final MatchLifecycleApi matchLifecycleApi;
    private final CapacityAllocationService capacityAllocationService;

    @PersistenceContext
    private EntityManager entityManager;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onInvoiceVoiding(InvoiceVoidingEvent event) {
        Optional<MatchProposal> active = matchLifecycleApi.findActiveMatchByInvoiceId(event.invoiceId());
        if (active.isEmpty()) {
            return;
        }
        capacityAllocationService.releaseAll(active.get().id());
        // releaseAll cập nhật match_line bằng native SQL, cần nạp lại entity trước khi đổi trạng thái
        entityManager.flush();
        entityManager.clear();

        matchLifecycleApi.markCancelled(active.get().id(), event.actorId(), "Hủy hóa đơn: " + event.reason());
    }
}
