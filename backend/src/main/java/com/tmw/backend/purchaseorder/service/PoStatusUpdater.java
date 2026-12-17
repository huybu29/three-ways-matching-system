package com.tmw.backend.purchaseorder.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.allocation.api.PoLineCapacityChanged;
import com.tmw.backend.allocation.repository.PoLineCapacityRepository;
import com.tmw.backend.purchaseorder.PoStatus;
import com.tmw.backend.purchaseorder.entity.PoLineCapacity;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.repository.PurchaseOrderRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class PoStatusUpdater {

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PoLineCapacityRepository capacityRepository;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onCapacityChanged(PoLineCapacityChanged event) {
        if (event == null || event.poLineId() == null) {
            return;
        }
        purchaseOrderRepository.findPurchaseOrderIdByLineId(event.poLineId())
                .ifPresent(this::recalculatePoStatus);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public PoStatus recalculatePoStatus(UUID purchaseOrderId) {
        PurchaseOrder po = purchaseOrderRepository.findWithLinesById(purchaseOrderId).orElse(null);
        if (po == null) {
            return null;
        }
        if (po.getStatus() == PoStatus.CLOSED) {
            return PoStatus.CLOSED;
        }

        List<PurchaseOrderLine> lines = po.getLines();
        if (lines.isEmpty()) {
            return po.getStatus();
        }

        List<UUID> lineIds = lines.stream().map(PurchaseOrderLine::getId).toList();
        Map<UUID, PoLineCapacity> capacityByLineId = capacityRepository.findAllByPoLineIdIn(lineIds).stream()
                .collect(Collectors.toMap(PoLineCapacity::getPoLineId, Function.identity()));

        PoStatus targetStatus = determineTargetStatus(lines, capacityByLineId);
        if (targetStatus != po.getStatus()) {
            PoStatus previous = po.getStatus();
            po.changeStatus(targetStatus);
            purchaseOrderRepository.save(po);
            log.info("PO {} ({}) chuyển trạng thái {} -> {}", po.getPoNumber(), po.getId(), previous, targetStatus);
        }
        return po.getStatus();
    }

    static PoStatus determineTargetStatus(
            List<PurchaseOrderLine> lines,
            Map<UUID, PoLineCapacity> capacityByLineId
    ) {
        boolean anyAllocated = false;
        boolean allFullyAllocated = true;

        for (PurchaseOrderLine line : lines) {
            PoLineCapacity cap = capacityByLineId.get(line.getId());
            BigDecimal allocatedQty = (cap != null) ? cap.getAllocatedQty() : BigDecimal.ZERO;
            BigDecimal orderedQty = line.getOrderedQty();

            if (allocatedQty.compareTo(BigDecimal.ZERO) > 0) {
                anyAllocated = true;
            }
            if (allocatedQty.compareTo(orderedQty) < 0) {
                allFullyAllocated = false;
            }
        }

        if (allFullyAllocated) {
            return PoStatus.FULLY_INVOICED;
        }
        if (anyAllocated) {
            return PoStatus.PARTIALLY_INVOICED;
        }
        return PoStatus.OPEN;
    }
}