package com.tmw.backend.seed;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.entity.MatchException;
import com.tmw.backend.matchexception.repository.MatchExceptionRepository;
import com.tmw.backend.posting.entity.JournalEntry;
import com.tmw.backend.posting.repository.JournalEntryRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.seed.batch4.enabled", havingValue = "true")
public class DemoSeedBatch4 implements ApplicationRunner {

    public static final String PO_PREFIX = "SEED4-PO-";
    public static final String GRN_PREFIX = "SEED4-GRN-";
    public static final String JE_PREFIX = "JE-SEED4-";

    public static final List<String> SCENARIOS = List.of(
            "S4HAPPY_PROPOSED",
            "S4HAPPY_APPROVED",
            "S4POSTED",
            "S4REJECT_RELEASE",
            "S4VARIANCE_OVERRIDE",
            "S4MISSING_GRN"
    );

    private static final String DEFAULT_CURRENCY = CurrencyCode.VND.name();
    private static final String MATCH_TYPE_THREE_WAY = "THREE_WAY";
    private static final BigDecimal VAT_RATE_10 = new BigDecimal("0.1000");

    private final JdbcTemplate jdbcTemplate;
    private final PlatformTransactionManager transactionManager;
    private final CapacityAllocationService capacityAllocationService;
    private final MatchExceptionRepository matchExceptionRepository;
    private final JournalEntryRepository journalEntryRepository;

    @Override
    public void run(ApplicationArguments args) {
        Integer existing = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM purchase_order WHERE po_number LIKE ?",
                Integer.class,
                PO_PREFIX + "%"
        );
        if (existing != null && existing > 0) {
            log.info("DemoSeedBatch4: Đã tồn tại {} PO với prefix '{}', bỏ qua seed.", existing, PO_PREFIX);
            return;
        }

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> seedAllScenarios());
    }

    private void seedAllScenarios() {
        ActorSet actors = resolveDistinctActors();
        SupplierRef supplier = resolveSupplier();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        seedHappyProposed(supplier, actors, today);
        seedHappyApproved(supplier, actors, today, now);
        seedPosted(supplier, actors, today, now);
        seedRejectRelease(supplier, actors, today);
        seedVarianceOverride(supplier, actors, today);
        seedMissingGrn(supplier, actors, today);

        log.info(
                "DemoSeedBatch4: Đã seed xong {} kịch bản (prefix='{}', matcher={}, approver={}, poster={}).",
                SCENARIOS.size(), PO_PREFIX, actors.matcherId(), actors.approverId(), actors.posterId()
        );
    }

    private void seedHappyProposed(SupplierRef supplier, ActorSet actors, LocalDate today) {
        BigDecimal qty = qty("10");
        BigDecimal price = money("100000");
        BigDecimal amount = lineAmount(qty, price);
        BigDecimal vat = vatAmount(amount, VAT_RATE_10);

        PoGrnRef pg = insertPoAndOptionalGrn(
                PO_PREFIX + "001", GRN_PREFIX + "001", supplier.id(),
                "S4-ITEM-001", "Thiết bị demo S4HAPPY_PROPOSED", qty, price, true, today, actors.matcherId()
        );
        capacityAllocationService.addReceived(pg.poLineId(), qty, amount);
        capacityAllocationService.reserve(pg.poLineId(), qty, amount);

        InvoiceRef inv = insertInvoiceAndLine(
                supplier, pg.poId(), pg.poLineId(), "S4HP", "000001", today,
                "MATCHED", amount, vat, qty, qty, price, VAT_RATE_10,
                "S4-ITEM-001", actors.matcherId(), null, null, null
        );

        insertMatchAndLine(
                inv, pg, "PROPOSED", "RESERVED", score("1.0000"), false,
                "S4HAPPY_PROPOSED: Sẵn sàng cho APPROVER duyệt",
                actors.matcherId(), null, null, null, null, 0L,
                qty, price, price, amount, qty,
                money("0"), money("0"), money("0"), money("0"), money("0"), true
        );
    }

    private void seedHappyApproved(SupplierRef supplier, ActorSet actors, LocalDate today, OffsetDateTime now) {
        BigDecimal qty = qty("10");
        BigDecimal price = money("100000");
        BigDecimal amount = lineAmount(qty, price);
        BigDecimal vat = vatAmount(amount, VAT_RATE_10);

        PoGrnRef pg = insertPoAndOptionalGrn(
                PO_PREFIX + "002", GRN_PREFIX + "002", supplier.id(),
                "S4-ITEM-002", "Thiết bị demo S4HAPPY_APPROVED", qty, price, true, today, actors.matcherId()
        );
        capacityAllocationService.addReceived(pg.poLineId(), qty, amount);
        capacityAllocationService.reserve(pg.poLineId(), qty, amount);

        InvoiceRef inv = insertInvoiceAndLine(
                supplier, pg.poId(), pg.poLineId(), "S4HA", "000002", today,
                "APPROVED", amount, vat, qty, qty, price, VAT_RATE_10,
                "S4-ITEM-002", actors.matcherId(), actors.approverId(), null, null
        );

        insertMatchAndLine(
                inv, pg, "APPROVED", "RESERVED", score("1.0000"), false,
                "S4HAPPY_APPROVED: Đã duyệt, sẵn sàng cho POSTER hạch toán",
                actors.matcherId(), actors.approverId(), now, null, null, 1L,
                qty, price, price, amount, qty,
                money("0"), money("0"), money("0"), money("0"), money("0"), true
        );
    }

    private void seedPosted(SupplierRef supplier, ActorSet actors, LocalDate today, OffsetDateTime now) {
        BigDecimal qty = qty("10");
        BigDecimal price = money("100000");
        BigDecimal amount = lineAmount(qty, price);
        BigDecimal vat = vatAmount(amount, VAT_RATE_10);
        BigDecimal total = amount.add(vat);

        PoGrnRef pg = insertPoAndOptionalGrn(
                PO_PREFIX + "003", GRN_PREFIX + "003", supplier.id(),
                "S4-ITEM-003", "Thiết bị demo S4POSTED", qty, price, true, today, actors.matcherId()
        );
        capacityAllocationService.addReceived(pg.poLineId(), qty, amount);
        capacityAllocationService.reserve(pg.poLineId(), qty, amount);
        capacityAllocationService.confirm(pg.poLineId(), qty, amount);

        InvoiceRef inv = insertInvoiceAndLine(
                supplier, pg.poId(), pg.poLineId(), "S4PO", "000003", today,
                "POSTED", amount, vat, qty, qty, price, VAT_RATE_10,
                "S4-ITEM-003", actors.matcherId(), actors.approverId(), actors.posterId(), now
        );

        UUID matchId = insertMatchAndLine(
                inv, pg, "POSTED", "ALLOCATED", score("1.0000"), false,
                "S4POSTED: Đã hạch toán, bất biến (void phải trả 409)",
                actors.matcherId(), actors.approverId(), now, actors.posterId(), now, 2L,
                qty, price, price, amount, qty,
                money("0"), money("0"), money("0"), money("0"), money("0"), true
        );

        JournalEntry entry = new JournalEntry(
                JE_PREFIX + "000003",
                matchId,
                inv.invoiceId(),
                supplier.id(),
                today,
                CurrencyCode.VND,
                total,
                vat,
                actors.posterId(),
                "S4POSTED: Bút toán demo Giai đoạn 4 (chưa gắn payment instruction)"
        );
        journalEntryRepository.saveAndFlush(entry);
    }

    private void seedRejectRelease(SupplierRef supplier, ActorSet actors, LocalDate today) {
        BigDecimal orderedQty = qty("10");
        BigDecimal matchedQty = qty("6");
        BigDecimal price = money("200000");
        BigDecimal receivedAmount = lineAmount(orderedQty, price);
        BigDecimal matchedAmount = lineAmount(matchedQty, price);
        BigDecimal vat = vatAmount(matchedAmount, VAT_RATE_10);

        PoGrnRef pg = insertPoAndOptionalGrn(
                PO_PREFIX + "004", GRN_PREFIX + "004", supplier.id(),
                "S4-ITEM-004", "Thiết bị demo S4REJECT_RELEASE", orderedQty, price, true, today, actors.matcherId()
        );
        capacityAllocationService.addReceived(pg.poLineId(), orderedQty, receivedAmount);
        capacityAllocationService.reserve(pg.poLineId(), matchedQty, matchedAmount);

        InvoiceRef inv = insertInvoiceAndLine(
                supplier, pg.poId(), pg.poLineId(), "S4RJ", "000004", today,
                "MATCHED", matchedAmount, vat, matchedQty, matchedQty, price, VAT_RATE_10,
                "S4-ITEM-004", actors.matcherId(), null, null, null
        );

        insertMatchAndLine(
                inv, pg, "PROPOSED", "RESERVED", score("1.0000"), false,
                "S4REJECT_RELEASE: Test từ chối hoàn 6.0000 vào po_line_capacity",
                actors.matcherId(), null, null, null, null, 0L,
                matchedQty, price, price, matchedAmount, orderedQty,
                money("-4"), money("-40"), money("0"), money("0"), money("0"), true
        );
    }

    private void seedVarianceOverride(SupplierRef supplier, ActorSet actors, LocalDate today) {
        BigDecimal qty = qty("10");
        BigDecimal poPrice = money("100000");
        BigDecimal invPrice = money("115000");
        BigDecimal poAmount = lineAmount(qty, poPrice);
        BigDecimal invAmount = lineAmount(qty, invPrice);
        BigDecimal vat = vatAmount(invAmount, VAT_RATE_10);
        BigDecimal priceVariance = invPrice.subtract(poPrice).setScale(4, RoundingMode.HALF_UP);
        BigDecimal amountVariance = invAmount.subtract(poAmount).setScale(4, RoundingMode.HALF_UP);

        PoGrnRef pg = insertPoAndOptionalGrn(
                PO_PREFIX + "005", GRN_PREFIX + "005", supplier.id(),
                "S4-ITEM-005", "Thiết bị demo S4VARIANCE_OVERRIDE", qty, poPrice, true, today, actors.matcherId()
        );
        capacityAllocationService.addReceived(pg.poLineId(), qty, poAmount);
        capacityAllocationService.reserve(pg.poLineId(), qty, poAmount);

        InvoiceRef inv = insertInvoiceAndLine(
                supplier, pg.poId(), pg.poLineId(), "S4OV", "000005", today,
                "EXCEPTION", invAmount, vat, qty, qty, invPrice, VAT_RATE_10,
                "S4-ITEM-005", actors.matcherId(), null, null, null
        );

        UUID matchId = insertMatchAndLine(
                inv, pg, "PROPOSED", "RESERVED", score("0.7800"), true,
                "S4VARIANCE_OVERRIDE: Lệch giá +15%, chờ OVERRIDE_TOLERANCE",
                actors.matcherId(), null, null, null, null, 0L,
                qty, invPrice, poPrice, invAmount, qty,
                money("0"), money("0"), priceVariance, money("15"), amountVariance, false
        );

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("scenario", "S4VARIANCE_OVERRIDE");
        details.put("po_unit_price", poPrice.toPlainString());
        details.put("invoice_unit_price", invPrice.toPlainString());
        details.put("price_variance", priceVariance.toPlainString());
        details.put("price_variance_pct", "15.0000");
        details.put("amount_variance", amountVariance.toPlainString());

        MatchException ex = new MatchException(
                inv.invoiceId(),
                inv.invoiceLineId(),
                pg.poLineId(),
                matchId,
                ExceptionType.PRICE_VARIANCE,
                "Đơn giá hóa đơn (115,000) vượt đơn giá PO (100,000) là +15%",
                details
        );
        matchExceptionRepository.saveAndFlush(ex);
    }

    private void seedMissingGrn(SupplierRef supplier, ActorSet actors, LocalDate today) {
        BigDecimal qty = qty("10");
        BigDecimal price = money("150000");
        BigDecimal amount = lineAmount(qty, price);
        BigDecimal vat = vatAmount(amount, VAT_RATE_10);

        PoGrnRef pg = insertPoAndOptionalGrn(
                PO_PREFIX + "006", null, supplier.id(),
                "S4-ITEM-006", "Thiết bị demo S4MISSING_GRN", qty, price, false, today, actors.matcherId()
        );

        InvoiceRef inv = insertInvoiceAndLine(
                supplier, pg.poId(), pg.poLineId(), "S4MG", "000006", today,
                "EXCEPTION", amount, vat, qty, money("0"), price, VAT_RATE_10,
                "S4-ITEM-006", actors.matcherId(), null, null, null
        );

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("scenario", "S4MISSING_GRN");
        details.put("ordered_qty", qty.toPlainString());
        details.put("received_qty", "0.0000");
        details.put("invoice_qty", qty.toPlainString());
        details.put("rematch_recommended", false);

        MatchException ex = new MatchException(
                inv.invoiceId(),
                inv.invoiceLineId(),
                pg.poLineId(),
                null,
                ExceptionType.MISSING_GRN,
                "Chưa có phiếu nhập kho (GRN) cho dòng PO " + PO_PREFIX + "006",
                details
        );
        matchExceptionRepository.saveAndFlush(ex);
    }

    // -------------------------------------------------------------------------
    // Helpers đọc dữ liệu nền (app_user, supplier)
    // -------------------------------------------------------------------------

    private ActorSet resolveDistinctActors() {
        List<UUID> picked = new ArrayList<>();
        UUID matcherId = findDistinctActorIdByRole("MATCHER", picked);
        picked.add(matcherId);
        UUID approverId = findDistinctActorIdByRole("APPROVER", picked);
        picked.add(approverId);
        UUID posterId = findDistinctActorIdByRole("POSTER", picked);

        if (matcherId.equals(approverId) || approverId.equals(posterId) || matcherId.equals(posterId)) {
            throw new IllegalStateException("DemoSeedBatch4 yêu cầu 3 actor khác nhau (MATCHER != APPROVER != POSTER).");
        }
        return new ActorSet(matcherId, approverId, posterId);
    }

    private UUID findDistinctActorIdByRole(String role, List<UUID> excludedIds) {
        StringBuilder sql = new StringBuilder("""
                SELECT u.id
                FROM app_user u
                JOIN user_role r ON r.user_id = u.id
                WHERE UPPER(REPLACE(r.role, 'ROLE_', '')) = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(role);

        if (!excludedIds.isEmpty()) {
            sql.append(" AND u.id NOT IN (");
            sql.append(String.join(",", excludedIds.stream().map(id -> "?").toList()));
            sql.append(")");
            params.addAll(excludedIds);
        }
        sql.append(" ORDER BY u.created_at ASC, u.id ASC LIMIT 1");

        List<UUID> rows = jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                params.toArray()
        );
        if (rows.isEmpty()) {
            throw new IllegalStateException(
                    "DemoSeedBatch4: Không tìm thấy tài khoản tách biệt có vai trò " + role
                            + " trong bảng app_user (đảm bảo IdentityDataSeeder đã chạy trước)."
            );
        }
        return rows.get(0);
    }

    private SupplierRef resolveSupplier() {
        List<SupplierRef> rows = jdbcTemplate.query(
                "SELECT id, tax_code FROM supplier ORDER BY created_at ASC, id ASC LIMIT 1",
                (rs, rowNum) -> new SupplierRef(
                        rs.getObject("id", UUID.class),
                        rs.getString("tax_code")
                )
        );
        if (rows.isEmpty()) {
            throw new IllegalStateException(
                    "DemoSeedBatch4: Chưa có nhà cung cấp nào trong bảng supplier (hãy seed master data hoặc bật app.seed.batch3.enabled=true trước)."
            );
        }
        return rows.get(0);
    }

    // -------------------------------------------------------------------------
    // Helpers chèn dữ liệu (khớp 100% V1–V5 & V202612221905)
    // -------------------------------------------------------------------------

    private PoGrnRef insertPoAndOptionalGrn(
            String poNumber,
            String grnNumber,
            UUID supplierId,
            String itemCode,
            String description,
            BigDecimal orderedQty,
            BigDecimal unitPrice,
            boolean createGrn,
            LocalDate date,
            UUID createdBy
    ) {
        UUID poId = UUID.randomUUID();
        UUID poLineId = UUID.randomUUID();
        BigDecimal orderedAmount = lineAmount(orderedQty, unitPrice);

        // purchase_order không có cột created_by; bổ sung total_amount khớp V3
        jdbcTemplate.update("""
                INSERT INTO purchase_order (
                    id, po_number, supplier_id, order_date, currency, total_amount, status, version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, 'OPEN', 0, NOW(), NOW())
                """,
                poId, poNumber, supplierId, Date.valueOf(date), DEFAULT_CURRENCY, orderedAmount
        );

        jdbcTemplate.update("""
                INSERT INTO po_line (
                    id, purchase_order_id, line_no, item_code, description, ordered_qty, unit_price, vat_rate, created_at, updated_at
                ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, NOW(), NOW())
                """,
                poLineId, poId, itemCode, description, orderedQty, unitPrice, VAT_RATE_10
        );

        // po_line_capacity không có cột created_at / updated_at (khớp V3)
        jdbcTemplate.update("""
                INSERT INTO po_line_capacity (
                    po_line_id, ordered_qty, ordered_amount,
                    received_qty, received_amount,
                    reserved_qty, reserved_amount,
                    allocated_qty, allocated_amount,
                    version
                ) VALUES (?, ?, ?, 0.0000, 0.0000, 0.0000, 0.0000, 0.0000, 0.0000, 0)
                """,
                poLineId, orderedQty, orderedAmount
        );

        UUID grnLineId = null;
        if (createGrn && grnNumber != null) {
            UUID grnId = UUID.randomUUID();
            grnLineId = UUID.randomUUID();
            jdbcTemplate.update("""
                    INSERT INTO goods_receipt (
                        id, grn_number, purchase_order_id, received_date, notes, created_by, version, created_at, updated_at
                    ) VALUES (?, ?, ?, ?, ?, ?, 0, NOW(), NOW())
                    """,
                    grnId, grnNumber, poId, Date.valueOf(date), "Seed Giai đoạn 4: " + poNumber, createdBy
            );
            jdbcTemplate.update("""
                    INSERT INTO goods_receipt_line (
                        id, goods_receipt_id, po_line_id, received_qty, notes, created_at, updated_at
                    ) VALUES (?, ?, ?, ?, ?, NOW(), NOW())
                    """,
                    grnLineId, grnId, poLineId, orderedQty, "Seed line " + itemCode
            );
        }

        return new PoGrnRef(poId, poLineId, grnLineId);
    }

    private InvoiceRef insertInvoiceAndLine(
            SupplierRef supplier,
            UUID poId,
            UUID poLineId,
            String series,
            String number,
            LocalDate issueDate,
            String status,
            BigDecimal subtotal,
            BigDecimal vatAmount,
            BigDecimal qty,
            BigDecimal matchedQty,
            BigDecimal unitPrice,
            BigDecimal vatRate,
            String itemCode,
            UUID createdBy,
            UUID approvedBy,
            UUID postedBy,
            OffsetDateTime postedAt
    ) {
        UUID invoiceId = UUID.randomUUID();
        UUID invoiceLineId = UUID.randomUUID();
        BigDecimal total = subtotal.add(vatAmount).setScale(4, RoundingMode.HALF_UP);

        jdbcTemplate.update("""
                INSERT INTO invoice (
                    id, supplier_id, supplier_tax_code, purchase_order_id,
                    invoice_series, invoice_number, issue_date, currency, status,
                    subtotal, vat_amount, total,
                    created_by, approved_by, posted_by, posted_at,
                    version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, NOW(), NOW())
                """,
                invoiceId, supplier.id(), supplier.taxCode(), poId,
                series, number, Date.valueOf(issueDate), DEFAULT_CURRENCY, status,
                subtotal, vatAmount, total,
                createdBy, approvedBy, postedBy, postedAt
        );

        jdbcTemplate.update("""
                INSERT INTO invoice_line (
                    id, invoice_id, po_line_id, line_no, item_code, description,
                    qty, matched_qty, unit_price, vat_rate, created_at, updated_at
                ) VALUES (?, ?, ?, 1, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                """,
                invoiceLineId, invoiceId, poLineId, itemCode, "Dòng hóa đơn seed " + series + "-" + number,
                qty, matchedQty, unitPrice, vatRate
        );

        return new InvoiceRef(invoiceId, invoiceLineId);
    }

    private UUID insertMatchAndLine(
            InvoiceRef inv,
            PoGrnRef pg,
            String status,
            String allocationState,
            BigDecimal overallConfidence,
            boolean hasVarianceException,
            String summaryReason,
            UUID proposedBy,
            UUID approvedBy,
            OffsetDateTime approvedAt,
            UUID postedBy,
            OffsetDateTime postedAt,
            long version,
            BigDecimal matchedQty,
            BigDecimal invoiceUnitPrice,
            BigDecimal poUnitPrice,
            BigDecimal matchedAmount,
            BigDecimal referenceQty,
            BigDecimal qtyVariance,
            BigDecimal qtyVariancePct,
            BigDecimal priceVariance,
            BigDecimal priceVariancePct,
            BigDecimal amountVariance,
            boolean withinTolerance
    ) {
        UUID matchId = UUID.randomUUID();
        UUID matchLineId = UUID.randomUUID();
        // DB không cho thêm dòng vào đối chiếu đã POSTED, nên tạo ở APPROVED rồi mới chuyển POSTED như luồng thật
        boolean posted = "POSTED".equals(status);

        jdbcTemplate.update("""
                INSERT INTO match (
                    id, invoice_id, status, source, allocation_state,
                    overall_confidence, tolerance_policy_id, has_variance_exception, summary_reason,
                    proposed_by, approved_by, approved_at, posted_by, posted_at,
                    version, created_at, updated_at
                ) VALUES (?, ?, ?, 'AUTO', ?, ?, NULL, ?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                """,
                matchId, inv.invoiceId(), posted ? "APPROVED" : status, allocationState,
                overallConfidence, hasVarianceException, summaryReason,
                proposedBy, approvedBy, approvedAt, posted ? null : postedBy, posted ? null : postedAt, version
        );

        jdbcTemplate.update("""
                INSERT INTO match_line (
                    id, match_id, line_no, invoice_line_id, po_id, po_line_id, grn_line_id,
                    match_type, matched_qty, invoice_unit_price, po_unit_price, matched_amount,
                    reference_qty, qty_variance, qty_variance_pct,
                    price_variance, price_variance_pct, amount_variance,
                    within_tolerance, tolerance_overridden, confidence_score, allocation_state,
                    created_at, updated_at
                ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, FALSE, ?, ?, NOW(), NOW())
                """,
                matchLineId, matchId, inv.invoiceLineId(), pg.poId(), pg.poLineId(), pg.grnLineId(),
                MATCH_TYPE_THREE_WAY, matchedQty, invoiceUnitPrice, poUnitPrice, matchedAmount,
                referenceQty, qtyVariance, qtyVariancePct,
                priceVariance, priceVariancePct, amountVariance,
                withinTolerance, overallConfidence, allocationState
        );

        if (posted) {
            jdbcTemplate.update(
                    "UPDATE match SET status = 'POSTED', posted_by = ?, posted_at = ? WHERE id = ?",
                    postedBy, postedAt, matchId
            );
        }

        return matchId;
    }

    private static BigDecimal qty(String v) {
        return new BigDecimal(v).setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(String v) {
        return new BigDecimal(v).setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal score(String v) {
        return new BigDecimal(v).setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal lineAmount(BigDecimal qty, BigDecimal unitPrice) {
        return qty.multiply(unitPrice).setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal vatAmount(BigDecimal subtotal, BigDecimal vatRate) {
        return subtotal.multiply(vatRate).setScale(4, RoundingMode.HALF_UP);
    }

    private record ActorSet(UUID matcherId, UUID approverId, UUID posterId) {}
    private record SupplierRef(UUID id, String taxCode) {}
    private record PoGrnRef(UUID poId, UUID poLineId, UUID grnLineId) {}
    private record InvoiceRef(UUID invoiceId, UUID invoiceLineId) {}
}