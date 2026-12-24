package com.tmw.backend.masterdata.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.masterdata.api.TaxFinding;
import com.tmw.backend.masterdata.api.TaxFinding.TaxFindingType;

@Component
public class TaxCrossChecker {

    private static final BigDecimal DEFAULT_VND_ROUNDING_TOLERANCE = BigDecimal.ONE;
    private static final BigDecimal DEFAULT_FX_ROUNDING_TOLERANCE = new BigDecimal("0.01");

    public record VatLine(UUID invoiceLineId, UUID poLineId, BigDecimal invoiceVatRate, BigDecimal poVatRate) {
        public VatLine(UUID invoiceLineId, BigDecimal invoiceVatRate, BigDecimal poVatRate) {
            this(invoiceLineId, null, invoiceVatRate, poVatRate);
        }
    }

    /** Phục vụ kiểm tra tổng tiền thuế khi hóa đơn có nhiều mức thuế suất và làm tròn. */
    public record TaxableLine(UUID invoiceLineId, BigDecimal taxableAmount, BigDecimal vatRate) {
    }

    public List<TaxFinding> check(String supplierTaxCode, String invoiceTaxCode, List<VatLine> lines) {
        return check(supplierTaxCode, invoiceTaxCode, lines, false);
    }

    /**
     * @param allowBranchOfParent true nếu nghiệp vụ chấp nhận hóa đơn chi nhánh (13 số) khớp gốc 10 số của NCC mẹ;
     *                            false (mặc định) yêu cầu khớp chính xác toàn bộ MST sau chuẩn hóa.
     */
    public List<TaxFinding> check(
            String supplierTaxCode,
            String invoiceTaxCode,
            List<VatLine> lines,
            boolean allowBranchOfParent
    ) {
        List<TaxFinding> findings = new ArrayList<>();

        String expectedTax = normalizeTaxCode(supplierTaxCode);
        String actualTax = normalizeTaxCode(invoiceTaxCode);
        if (!taxCodesMatch(expectedTax, actualTax, allowBranchOfParent)) {
            findings.add(new TaxFinding(
                    TaxFindingType.TAX_CODE_MISMATCH, null, null, expectedTax, actualTax,
                    "MST trên hóa đơn không khớp MST nhà cung cấp"
            ));
        }

        findings.addAll(checkVatRates(lines));
        return findings;
    }

    public List<TaxFinding> checkVatRates(List<VatLine> lines) {
        List<TaxFinding> findings = new ArrayList<>();
        if (lines != null) {
            for (VatLine line : lines) {
                if (line.invoiceVatRate() == null || line.poVatRate() == null
                        || line.invoiceVatRate().compareTo(line.poVatRate()) != 0) {
                    findings.add(new TaxFinding(
                            TaxFindingType.VAT_RATE_MISMATCH, line.invoiceLineId(), line.poLineId(),
                            plain(line.poVatRate()), plain(line.invoiceVatRate()),
                            "Thuế suất VAT trên hóa đơn không khớp PO"
                    ));
                }
            }
        }
        return findings;
    }

    /**
     * Gom nhóm theo từng mức thuế suất (ví dụ 0%, 5%, 8%, 10%), tính tổng tiền thuế kỳ vọng
     * (làm tròn HALF_UP theo đơn vị tiền tệ) và so sánh với vat_amount header của hóa đơn.
     */
    public List<TaxFinding> checkHeaderVatTotal(
            List<TaxableLine> lines,
            BigDecimal invoiceVatAmount,
            CurrencyCode currency,
            BigDecimal customTolerance
    ) {
        if (lines == null || lines.isEmpty() || invoiceVatAmount == null) {
            return List.of();
        }

        int scale = (currency == null || currency == CurrencyCode.VND) ? 0 : 2;
        BigDecimal tolerance = (customTolerance != null)
                ? customTolerance
                : (scale == 0 ? DEFAULT_VND_ROUNDING_TOLERANCE : DEFAULT_FX_ROUNDING_TOLERANCE);

        Map<BigDecimal, BigDecimal> baseByRate = new LinkedHashMap<>();
        BigDecimal sumLineRounded = BigDecimal.ZERO;

        for (TaxableLine line : lines) {
            if (line.taxableAmount() == null || line.vatRate() == null) {
                continue;
            }
            BigDecimal rateKey = line.vatRate().stripTrailingZeros();
            baseByRate.merge(rateKey, line.taxableAmount(), BigDecimal::add);
            sumLineRounded = sumLineRounded.add(
                    line.taxableAmount().multiply(line.vatRate()).setScale(scale, RoundingMode.HALF_UP)
            );
        }

        BigDecimal sumGroupRounded = BigDecimal.ZERO;
        for (Map.Entry<BigDecimal, BigDecimal> entry : baseByRate.entrySet()) {
            sumGroupRounded = sumGroupRounded.add(
                    entry.getValue().multiply(entry.getKey()).setScale(scale, RoundingMode.HALF_UP)
            );
        }

        BigDecimal diffGroup = invoiceVatAmount.subtract(sumGroupRounded).abs();
        BigDecimal diffLine = invoiceVatAmount.subtract(sumLineRounded).abs();
        BigDecimal bestDiff = diffGroup.min(diffLine);

        if (bestDiff.compareTo(tolerance) > 0) {
            BigDecimal expected = diffGroup.compareTo(diffLine) <= 0 ? sumGroupRounded : sumLineRounded;
            return List.of(new TaxFinding(
                    TaxFindingType.VAT_RATE_MISMATCH,
                    null,
                    null,
                    expected.toPlainString(),
                    invoiceVatAmount.toPlainString(),
                    String.format("Tổng tiền thuế VAT trên hóa đơn (%s) lệch quá ngưỡng làm tròn (%s) so với giá trị tính theo từng mức thuế (%s)",
                            invoiceVatAmount.toPlainString(), tolerance.toPlainString(), expected.toPlainString())
            ));
        }
        return List.of();
    }

    static boolean taxCodesMatch(String expected, String actual, boolean allowBranchOfParent) {
        if (expected == null || actual == null) {
            return false;
        }
        if (expected.equals(actual)) {
            return true;
        }
        if (!allowBranchOfParent) {
            return false;
        }
        // Chấp nhận chi nhánh 13 số (xxxxxxxxxx-yyy) khớp với công ty mẹ 10 số;
        // KHÔNG chấp nhận hai chi nhánh khác nhau (-001 vs -002) hoặc khác gốc 10 số.
        return (expected.length() == 10 && actual.startsWith(expected + "-"))
                || (actual.length() == 10 && expected.startsWith(actual + "-"));
    }

    static String normalizeTaxCode(String value) {
        if (value == null) {
            return null;
        }
        // Chuẩn hóa khoảng trắng và dấu gạch ngang Unicode (en/em-dash)
        String v = value.replace('–', '-').replace('—', '-').replaceAll("\\s+", "");
        if (v.isEmpty()) {
            return null;
        }
        // Nếu người dùng nhập liền 13 chữ số không dấu gạch (vd: 0101234567001) -> 0101234567-001
        if (v.matches("^\\d{13}$")) {
            return v.substring(0, 10) + "-" + v.substring(10);
        }
        return v;
    }

    private static String plain(BigDecimal v) {
        return v == null ? null : v.toPlainString();
    }
}