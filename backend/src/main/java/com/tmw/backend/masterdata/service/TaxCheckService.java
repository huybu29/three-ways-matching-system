package com.tmw.backend.masterdata.service;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.masterdata.api.TaxCheckApi;
import com.tmw.backend.masterdata.api.TaxFinding;
import com.tmw.backend.masterdata.api.TaxFinding.TaxFindingType;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.matchexception.api.CreateMatchExceptionCommand;
import com.tmw.backend.matchexception.api.ExceptionDetailsStandard;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class TaxCheckService implements TaxCheckApi {

    private final SupplierRepository supplierRepository;
    private final TaxCrossChecker taxCrossChecker;
    private final ExceptionFactoryService exceptionFactoryService;

    @Override
    @Transactional
    public List<MatchExceptionDto> checkAndRecord(
            UUID invoiceId,
            UUID matchId,
            UUID supplierId,
            String invoiceTaxCode,
            List<LineVat> lines
    ) {
        if (invoiceId == null || supplierId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "invoiceId và supplierId không được để trống");
        }
        Supplier supplier = supplierRepository.findById(supplierId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy nhà cung cấp: " + supplierId));

        List<TaxFinding> findings = taxCrossChecker.check(supplier.getTaxCode(), invoiceTaxCode, toVatLines(lines));
        if (findings.isEmpty()) {
            return List.of();
        }

        List<CreateMatchExceptionCommand> commands = findings.stream()
                .map(f -> toCommand(invoiceId, matchId, f))
                .toList();
        return exceptionFactoryService.createBatchIdempotent(commands);
    }

    @Override
    @Transactional
    public List<MatchExceptionDto> checkVatRatesAndRecord(
            UUID invoiceId,
            UUID matchId,
            List<LineVat> lines
    ) {
        if (invoiceId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "invoiceId không được để trống");
        }
        List<TaxFinding> findings = taxCrossChecker.checkVatRates(toVatLines(lines));
        if (findings.isEmpty()) {
            return List.of();
        }
        List<CreateMatchExceptionCommand> commands = findings.stream()
                .map(f -> toCommand(invoiceId, matchId, f))
                .toList();
        return exceptionFactoryService.createBatchIdempotent(commands);
    }

    private static List<TaxCrossChecker.VatLine> toVatLines(List<LineVat> lines) {
        return lines == null ? List.of() : lines.stream()
                .map(l -> new TaxCrossChecker.VatLine(
                        l.invoiceLineId(), l.poLineId(), l.invoiceVatRate(), l.poVatRate()))
                .toList();
    }

    private static CreateMatchExceptionCommand toCommand(UUID invoiceId, UUID matchId, TaxFinding f) {
        boolean isCode = f.type() == TaxFindingType.TAX_CODE_MISMATCH;
        return new CreateMatchExceptionCommand(
                invoiceId,
                f.invoiceLineId(),
                f.poLineId(),
                matchId,
                isCode ? ExceptionType.TAX_CODE_MISMATCH : ExceptionType.TAX_RATE_MISMATCH,
                f.message() + " (kỳ vọng: " + f.expected() + ", thực tế: " + f.actual() + ")",
                ExceptionDetailsStandard.taxMismatchDetails(
                        isCode ? "supplier_tax_code" : "vat_rate", f.expected(), f.actual())
        );
    }
}