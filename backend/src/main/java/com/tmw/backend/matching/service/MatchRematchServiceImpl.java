package com.tmw.backend.matching.service;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.invoice.api.InvoiceApi;
import com.tmw.backend.invoice.api.InvoiceInfo;
import com.tmw.backend.invoice.api.InvoiceLifecycleApi;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.matching.api.MatchLifecycleApi;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.matching.api.MatchRematchApi;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MatchRematchServiceImpl implements MatchRematchApi {

    private final MatchLifecycleApi matchLifecycleApi;
    private final InvoiceApi invoiceApi;
    private final InvoiceLifecycleApi invoiceLifecycleApi;
    private final CapacityAllocationService capacityAllocationService;
    private final MatchRunService matchRunService;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    @Transactional
    public Optional<MatchProposal> rematch(UUID invoiceId, UUID triggeredBy, String reason) {
        if (invoiceId == null || triggeredBy == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Thiếu invoiceId hoặc triggeredBy khi rematch");
        }
        String effectiveReason = (reason == null || reason.isBlank()) ? "REMATCH từ hàng đợi ngoại lệ" : reason.trim();

        Optional<MatchProposal> activeOpt = matchLifecycleApi.findActiveMatchByInvoiceId(invoiceId);
        if (activeOpt.isPresent()) {
            MatchProposal active = activeOpt.get();
            capacityAllocationService.releaseAll(active.id());
            entityManager.flush();
            entityManager.clear();

            matchLifecycleApi.markCancelled(active.id(), triggeredBy, effectiveReason);
        } else {
            // Không có Match active (vd: hóa đơn bị chặn ở EXCEPTION do MISSING_GRN) -> đưa về RECEIVED trước khi rematch
            InvoiceInfo invoice = invoiceApi.findById(invoiceId)
                    .orElseThrow(() -> new BusinessException(
                            ErrorCode.RESOURCE_NOT_FOUND, "Không tìm thấy hóa đơn: " + invoiceId
                    ));
            if (invoice.status() == InvoiceStatus.EXCEPTION) {
                invoiceLifecycleApi.resetToReceived(invoiceId);
            }
        }

        matchRunService.runAutoMatch(invoiceId, triggeredBy);
        return matchLifecycleApi.findActiveMatchByInvoiceId(invoiceId);
    }
}