package com.tmw.backend.seed;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import com.tmw.backend.audit.api.AuditContext;
import com.tmw.backend.audit.api.AuditContextHolder;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.goodsreceipt.dto.CreateGoodsReceiptRequest;
import com.tmw.backend.goodsreceipt.dto.GoodsReceiptLineRequest;
import com.tmw.backend.goodsreceipt.service.GoodsReceiptService;
import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.identity.domain.AppUserRepository;
import com.tmw.backend.identity.domain.Role;
import com.tmw.backend.invoice.dto.CreateInvoiceRequest;
import com.tmw.backend.invoice.dto.InvoiceLineRequest;
import com.tmw.backend.invoice.service.InvoiceService;
import com.tmw.backend.masterdata.dto.TolerancePolicyRequest;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.masterdata.service.TolerancePolicyService;
import com.tmw.backend.matching.service.MatchRunService;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Tám loại ngoại lệ của FR-21, mỗi loại một hóa đơn. Ngoại lệ không được chèn sẵn mà do chính hệ thống sinh ra
 * khi nhập chứng từ và chạy đối chiếu, dưới tài khoản matcher. Cách xử lý từng loại: docs/demo-exceptions.md.
 */
@Slf4j
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.seed.batch5.enabled", havingValue = "true")
public class DemoSeedBatch5 implements ApplicationRunner {

    public static final String SUPPLIER_CODE = "SUP-DEMO-NGOAILE";
    public static final String INVOICE_SERIES = "1C26TNL";
    public static final String PO_PREFIX = "PO-NGOAILE-";

    private static final String MATCHER_USERNAME = "matcher";
    private static final String OTHER_TAX_CODE = "0398765430";
    private static final BigDecimal VAT_10 = new BigDecimal("0.1000");
    private static final BigDecimal VAT_08 = new BigDecimal("0.0800");

    private final JdbcTemplate jdbcTemplate;
    private final AppUserRepository appUserRepository;
    private final SupplierRepository supplierRepository;
    private final TolerancePolicyService tolerancePolicyService;
    private final PurchaseOrderService purchaseOrderService;
    private final GoodsReceiptService goodsReceiptService;
    private final InvoiceService invoiceService;
    private final MatchRunService matchRunService;

    @Override
    public void run(ApplicationArguments args) {
        Integer existing = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM supplier WHERE code = ?", Integer.class, SUPPLIER_CODE);
        if (existing != null && existing > 0) {
            log.info("DemoSeedBatch5: Đã có nhà cung cấp {}, bỏ qua seed.", SUPPLIER_CODE);
            return;
        }

        UUID matcherId = appUserRepository.findByUsername(MATCHER_USERNAME)
                .orElseThrow(() -> new IllegalStateException("DemoSeedBatch5 cần tài khoản '" + MATCHER_USERNAME + "'"))
                .getId();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new AuthenticatedUser(matcherId, MATCHER_USERNAME, Set.of(Role.MATCHER)), null,
                List.of(new SimpleGrantedAuthority("ROLE_MATCHER"))));
        AuditContextHolder.setContext(new AuditContext(matcherId, List.of("MATCHER"), "demo-seed-batch5", null));
        try {
            seed(matcherId);
        } finally {
            AuditContextHolder.clear();
            SecurityContextHolder.clearContext();
        }
    }

    private void seed(UUID matcherId) {
        UUID supplierId = supplierRepository.saveAndFlush(new Supplier(
                SUPPLIER_CODE, "Công ty TNHH Bảo Hộ Lao Động Miền Nam (demo ngoại lệ)", "0398765432",
                "Quận 7, TP. Hồ Chí Minh")).getId();
        tolerancePolicyService.createAndReturnDto(new TolerancePolicyRequest(
                "Demo ngoại lệ: SL 2%, giá 1,5%, 10.000đ, bắt buộc GRN", supplierId, null, null, null,
                "2.0000", "1.5000", "10000.0000", true, false, true));

        // 1. Lệch giá: PO 10.000, hóa đơn 10.500 (+5%)
        PoRef price = po(supplierId, "01", "GANG-TAY", "Găng tay bảo hộ", "10", "10000", "10");
        match(matcherId, invoice(supplierId, "00000101", price, "10", "10500", VAT_10));

        // 2. Lệch số lượng: đã nhận 10, hóa đơn 12 (+20%)
        PoRef qty = po(supplierId, "02", "KHAU-TRANG", "Khẩu trang chống bụi (hộp)", "100", "50000", "10");
        match(matcherId, invoice(supplierId, "00000102", qty, "12", "50000", VAT_10));

        // 3. Thiếu GRN: hàng chưa về
        PoRef grn = po(supplierId, "03", "GIAY-BH", "Giày bảo hộ (đôi)", "10", "450000", null);
        match(matcherId, invoice(supplierId, "00000103", grn, "10", "450000", VAT_10));

        // 4. Hóa đơn trùng: nhập lại đúng ký hiệu và số của hóa đơn đã có
        PoRef dup = po(supplierId, "04", "MU-BH", "Mũ bảo hộ", "10", "120000", "10");
        invoice(supplierId, "00000104", dup, "10", "120000", VAT_10);
        try {
            invoice(supplierId, "00000104", dup, "10", "120000", VAT_10);
        } catch (BusinessException ex) {
            if (ex.getErrorCode() != ErrorCode.DUPLICATE_INVOICE) {
                throw ex;
            }
        }

        // 5. Sai thuế suất: PO 10%, hóa đơn 8%
        PoRef taxRate = po(supplierId, "05", "KINH-BH", "Kính bảo hộ", "10", "80000", "10");
        match(matcherId, invoice(supplierId, "00000105", taxRate, "10", "80000", VAT_08));

        // 6. Sai mã số thuế: hóa đơn ghi mã số thuế khác với danh mục nhà cung cấp
        PoRef taxCode = po(supplierId, "06", "AO-PQ", "Áo phản quang", "10", "95000", "10");
        UUID wrongTaxCode = invoice(supplierId, "00000106", taxCode, "10", "95000", VAT_10);
        jdbcTemplate.update("UPDATE invoice SET supplier_tax_code = ? WHERE id = ?", OTHER_TAX_CODE, wrongTaxCode);
        match(matcherId, wrongTaxCode);

        // 7. Vượt hạn mức: hóa đơn thứ nhất đã giữ hết 10, hóa đơn thứ hai xin thêm 5
        PoRef capacity = po(supplierId, "07", "DAY-AT", "Dây đai an toàn", "10", "350000", "10");
        match(matcherId, invoice(supplierId, "00000107", capacity, "10", "350000", VAT_10));
        match(matcherId, invoice(supplierId, "00000117", capacity, "5", "350000", VAT_10));

        // 8. Không có PO ứng viên: mặt hàng không nằm trên PO nào
        match(matcherId, invoice(supplierId, "00000108", new PoRef(null, null, "NL-BINH-CC"), "2", "600000", VAT_10));

        log.info("DemoSeedBatch5: Đã tạo 8 kịch bản ngoại lệ (ký hiệu hóa đơn {}).", INVOICE_SERIES);
    }

    /** receivedQty = null nghĩa là chưa nhập kho. */
    private PoRef po(UUID supplierId, String no, String item, String name, String orderedQty, String price, String receivedQty) {
        String itemCode = "NL-" + item;
        PurchaseOrder po = new PurchaseOrder(PO_PREFIX + no, supplierId, LocalDate.of(2026, 12, 1),
                com.tmw.backend.purchaseorder.CurrencyCode.VND);
        po.addLine(new PurchaseOrderLine(1, itemCode, name, new BigDecimal(orderedQty), new BigDecimal(price), VAT_10));
        PurchaseOrder saved = purchaseOrderService.createOrder(po);
        UUID poLineId = saved.getLines().get(0).getId();
        if (receivedQty != null) {
            goodsReceiptService.create(new CreateGoodsReceiptRequest(
                    "GRN-NGOAILE-" + no, saved.getId(), LocalDate.of(2026, 12, 5), "Dữ liệu demo ngoại lệ",
                    List.of(new GoodsReceiptLineRequest(poLineId, new BigDecimal(receivedQty), null))));
        }
        return new PoRef(saved.getId(), poLineId, itemCode);
    }

    private UUID invoice(UUID supplierId, String number, PoRef po, String qty, String price, BigDecimal vatRate) {
        return invoiceService.create(new CreateInvoiceRequest(
                supplierId, po.poId(), INVOICE_SERIES, number, LocalDate.of(2026, 12, 10), CurrencyCode.VND,
                null, null, null,
                List.of(new InvoiceLineRequest(1, po.poLineId(), po.itemCode(), "Dữ liệu demo ngoại lệ",
                        new BigDecimal(qty), new BigDecimal(price), vatRate)))).id();
    }

    private void match(UUID matcherId, UUID invoiceId) {
        matchRunService.runAutoMatch(invoiceId, matcherId);
    }

    private record PoRef(UUID poId, UUID poLineId, String itemCode) {
    }
}
