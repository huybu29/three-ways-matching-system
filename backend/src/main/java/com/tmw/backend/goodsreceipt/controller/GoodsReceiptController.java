package com.tmw.backend.goodsreceipt.controller;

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

import com.tmw.backend.common.pagination.CursorResponse;
import com.tmw.backend.goodsreceipt.dto.CreateGoodsReceiptRequest;
import com.tmw.backend.goodsreceipt.dto.GoodsReceiptResponse;
import com.tmw.backend.goodsreceipt.service.GoodsReceiptService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/goods-receipts")
@RequiredArgsConstructor
public class GoodsReceiptController {

    private final GoodsReceiptService goodsReceiptService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER', 'APPROVER', 'POSTER', 'AUDITOR')")
    public CursorResponse<GoodsReceiptResponse> list(
            @RequestParam(name = "purchase_order_id", required = false) UUID purchaseOrderId,
            @RequestParam(name = "grn_number", required = false) String grnNumber,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor
    ) {
        return goodsReceiptService.list(purchaseOrderId, grnNumber, limit, cursor);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER')")
    public ResponseEntity<GoodsReceiptResponse> create(@Valid @RequestBody CreateGoodsReceiptRequest request) {
        GoodsReceiptResponse created = goodsReceiptService.create(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .eTag("\"" + created.version() + "\"")
                .body(created);
    }

    @GetMapping("/{grnId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER', 'APPROVER', 'POSTER', 'AUDITOR')")
    public ResponseEntity<GoodsReceiptResponse> get(@PathVariable UUID grnId) {
        GoodsReceiptResponse found = goodsReceiptService.getById(grnId);
        return ResponseEntity.ok()
                .eTag("\"" + found.version() + "\"")
                .body(found);
    }
}