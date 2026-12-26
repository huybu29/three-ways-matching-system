package com.tmw.backend.report.controller;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.tmw.backend.report.dto.VatInputReportResponse;
import com.tmw.backend.report.service.VatInputReportService;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/reports")
@RequiredArgsConstructor
public class VatInputReportController {

    private final VatInputReportService vatInputReportService;

    @GetMapping("/vat-input")
    @PreAuthorize("hasAnyRole('AUDITOR', 'ADMIN', 'POSTER')")
    public VatInputReportResponse getVatInputReport(@RequestParam String period) {
        return vatInputReportService.generate(period);
    }
}