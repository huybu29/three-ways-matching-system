package com.tmw.backend.invoice.controller;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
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

import com.tmw.backend.common.etag.RequireIfMatch;
import com.tmw.backend.common.pagination.CursorResponse;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.invoice.dto.CreateInvoiceRequest;
import com.tmw.backend.invoice.dto.InvoiceResponse;
import com.tmw.backend.invoice.dto.VoidInvoiceRequest;
import com.tmw.backend.invoice.service.InvoiceService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/invoices")
@RequiredArgsConstructor
public class InvoiceController {

    private final InvoiceService invoiceService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER', 'APPROVER', 'POSTER', 'AUDITOR')")
    public CursorResponse<InvoiceResponse> list(
            @RequestParam(required = false) InvoiceStatus status,
            @RequestParam(name = "supplier_id", required = false) UUID supplierId,
            @RequestParam(name = "issue_date_from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate issueDateFrom,
            @RequestParam(name = "issue_date_to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate issueDateTo,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor
    ) {
        return invoiceService.list(status, supplierId, issueDateFrom, issueDateTo, limit, cursor);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER')")
    public ResponseEntity<InvoiceResponse> create(@Valid @RequestBody CreateInvoiceRequest request) {
        InvoiceResponse created = invoiceService.create(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .eTag("\"" + created.version() + "\"")
                .body(created);
    }

    @GetMapping("/{invoiceId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER', 'APPROVER', 'POSTER', 'AUDITOR')")
    public ResponseEntity<InvoiceResponse> get(@PathVariable UUID invoiceId) {
        InvoiceResponse found = invoiceService.getById(invoiceId);
        return ResponseEntity.ok()
                .eTag("\"" + found.version() + "\"")
                .body(found);
    }

    @PostMapping("/{invoiceId}/void")
    @RequireIfMatch
    @PreAuthorize("hasAnyRole('ADMIN', 'MATCHER', 'APPROVER')")
    public ResponseEntity<InvoiceResponse> voidInvoice(
            @PathVariable UUID invoiceId,
            @Valid @RequestBody VoidInvoiceRequest request
    ) {
        InvoiceResponse voided = invoiceService.voidInvoice(invoiceId, request);
        return ResponseEntity.ok()
                .eTag("\"" + voided.version() + "\"")
                .body(voided);
import com.tmw.backend.invoice.dto.InvoiceRequestDTO;
import com.tmw.backend.invoice.service.InvoiceService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

@RestController
@RequestMapping("/api/v1/invoices")
public class InvoiceController {

    @Autowired
    private InvoiceService invoiceService;

    @PostMapping
    public ResponseEntity<String> createInvoice(@RequestBody InvoiceRequestDTO request) {
        // Gọi Service để tự động tính tổng tiền từ các dòng chi tiết
        BigDecimal totalAmount = invoiceService.calculateTotalAmount(request);
        
        // Tạm thời trả về câu thông báo để chúng ta test thử
        return ResponseEntity.ok("Đã nhận được request! Tổng tiền Backend tự tính là: " + totalAmount);
    }
}