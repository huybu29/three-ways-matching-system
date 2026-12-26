package com.tmw.backend.purchaseorder.controller;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.tmw.backend.allocation.api.CapacitySnapshot;
import com.tmw.backend.common.etag.RequireIfMatch;
import com.tmw.backend.common.pagination.CursorResponse;
import com.tmw.backend.purchaseorder.PoStatus;
import com.tmw.backend.purchaseorder.dto.CreatePurchaseOrderRequest;
import com.tmw.backend.purchaseorder.dto.PurchaseOrderResponse;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService.VersionedPoResponse;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/purchase-orders")
@RequiredArgsConstructor
public class PurchaseOrderController {

    private final PurchaseOrderService purchaseOrderService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER', 'APPROVER', 'POSTER', 'AUDITOR')")
    public CursorResponse<PurchaseOrderResponse> list(
            @RequestParam(name = "supplier_id", required = false) UUID supplierId,
            @RequestParam(required = false) PoStatus status,
            @RequestParam(name = "po_number", required = false) String poNumber,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor
    ) {
        return purchaseOrderService.list(supplierId, status, poNumber, limit, cursor);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER')")
    public ResponseEntity<PurchaseOrderResponse> create(@Valid @RequestBody CreatePurchaseOrderRequest request) {
        VersionedPoResponse created = purchaseOrderService.createWithVersion(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .eTag("\"" + created.version() + "\"")
                .body(created.body());
    }

    @GetMapping("/{poId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER', 'APPROVER', 'POSTER', 'AUDITOR')")
    public ResponseEntity<PurchaseOrderResponse> get(@PathVariable UUID poId) {
        VersionedPoResponse found = purchaseOrderService.getWithVersion(poId);
        return ResponseEntity.ok()
                .eTag("\"" + found.version() + "\"")
                .body(found.body());
    }

    @GetMapping("/{poId}/lines/{lineId}/capacity")
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER', 'APPROVER', 'POSTER', 'AUDITOR')")
    public ResponseEntity<CapacitySnapshot> getLineCapacity(
            @PathVariable UUID poId,
            @PathVariable UUID lineId
    ) {
        return ResponseEntity.ok(purchaseOrderService.getLineCapacity(poId, lineId));
    }

    @PostMapping("/{poId}/close")
    @RequireIfMatch
    @PreAuthorize("hasAnyRole('ADMIN', 'APPROVER')")
    public ResponseEntity<PurchaseOrderResponse> close(@PathVariable UUID poId) {
        VersionedPoResponse closed = purchaseOrderService.closeWithVersion(poId);
        return ResponseEntity.ok()
                .eTag("\"" + closed.version() + "\"")
                .body(closed.body());
    }
}