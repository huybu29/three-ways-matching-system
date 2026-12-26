package com.tmw.backend.report.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.report.dto.VatInputReportResponse;
import com.tmw.backend.report.dto.VatInputReportResponse.VatRow;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class VatInputReportService {

    private static final Pattern MONTH_PATTERN = Pattern.compile("^(\\d{4})-(0[1-9]|1[0-2])$");
    private static final Pattern QUARTER_PATTERN = Pattern.compile("^(\\d{4})-Q([1-4])$");

    private final JdbcTemplate jdbcTemplate;

    @Transactional(readOnly = true)
    public VatInputReportResponse generate(String period) {
        DateRange range = parsePeriod(period);

        String sql = """
                SELECT
                    COALESCE(i.supplier_tax_code, s.tax_code) AS supplier_tax_code,
                    s.name AS supplier_name,
                    i.invoice_series,
                    i.invoice_number,
                    i.issue_date,
                    il.vat_rate,
                    SUM(ROUND(il.qty * il.unit_price, 4)) AS subtotal_before_tax,
                    SUM(ROUND(il.qty * il.unit_price * il.vat_rate, 4)) AS vat_amount
                FROM invoice i
                JOIN supplier s ON s.id = i.supplier_id
                JOIN invoice_line il ON il.invoice_id = i.id
                WHERE i.status = 'POSTED'
                  AND i.issue_date >= ?
                  AND i.issue_date <= ?
                GROUP BY
                    COALESCE(i.supplier_tax_code, s.tax_code),
                    s.name,
                    i.invoice_series,
                    i.invoice_number,
                    i.issue_date,
                    il.vat_rate
                ORDER BY i.issue_date ASC, i.invoice_series ASC, i.invoice_number ASC, il.vat_rate ASC
                """;

        List<VatRow> rows = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new VatRow(
                        rs.getString("supplier_tax_code"),
                        rs.getString("supplier_name"),
                        rs.getString("invoice_series"),
                        rs.getString("invoice_number"),
                        rs.getDate("issue_date").toLocalDate(),
                        scale(rs.getBigDecimal("subtotal_before_tax")),
                        scale(rs.getBigDecimal("vat_rate")),
                        scale(rs.getBigDecimal("vat_amount"))
                ),
                range.from(),
                range.to()
        );

        BigDecimal totalBeforeTax = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        BigDecimal totalVat = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        for (VatRow row : rows) {
            totalBeforeTax = totalBeforeTax.add(row.subtotalBeforeTax());
            totalVat = totalVat.add(row.vatAmount());
        }

        int invoiceCount = (int) rows.stream()
                .map(r -> r.supplierTaxCode() + "|" + r.invoiceSeries() + "|" + r.invoiceNumber())
                .distinct()
                .count();

        return new VatInputReportResponse(
                period.trim(),
                range.from(),
                range.to(),
                totalBeforeTax,
                totalVat,
                invoiceCount,
                rows
        );
    }

    static DateRange parsePeriod(String period) {
        if (period == null || period.isBlank()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Tham số period bắt buộc có định dạng YYYY-MM hoặc YYYY-Qn"
            );
        }
        String p = period.trim().toUpperCase();

        Matcher m = MONTH_PATTERN.matcher(p);
        if (m.matches()) {
            YearMonth ym = YearMonth.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
            return new DateRange(ym.atDay(1), ym.atEndOfMonth());
        }

        Matcher q = QUARTER_PATTERN.matcher(p);
        if (q.matches()) {
            int year = Integer.parseInt(q.group(1));
            int quarter = Integer.parseInt(q.group(2));
            int startMonth = (quarter - 1) * 3 + 1;
            YearMonth start = YearMonth.of(year, startMonth);
            YearMonth end = YearMonth.of(year, startMonth + 2);
            return new DateRange(start.atDay(1), end.atEndOfMonth());
        }

        throw new BusinessException(
                ErrorCode.VALIDATION_ERROR,
                "Định dạng period không hợp lệ (" + period + "), chấp nhận YYYY-MM hoặc YYYY-Qn"
        );
    }

    private static BigDecimal scale(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(4, RoundingMode.HALF_UP);
    }

    record DateRange(LocalDate from, LocalDate to) {}
}