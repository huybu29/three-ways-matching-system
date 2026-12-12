package com.tmw.backend.seed;

import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.goodsreceipt.entity.GoodsReceipt;
import com.tmw.backend.goodsreceipt.entity.GoodsReceiptLine;
import com.tmw.backend.goodsreceipt.repository.GoodsReceiptRepository;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Seed đợt 3 (BE-2): 200 hóa đơn mẫu, mỗi hóa đơn có PO riêng, bao phủ 10 kịch bản ngoại lệ.
 * Bật bằng app.seed.batch3.enabled=true. Chạy lại an toàn (bỏ qua nếu đã có dữ liệu SEED3).
 * Dùng service/repository của từng module nên không phụ thuộc tên cột trong SQL.
 * Mã series của hóa đơn cho biết kịch bản (xem SCENARIOS).
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.seed.batch3.enabled", havingValue = "true")
public class DemoSeedBatch3 implements ApplicationRunner {

    public static final int TOTAL_INVOICES = 200;
    public static final String PO_PREFIX = "SEED3-PO-";

    /** Mỗi hóa đơn thứ i thuộc kịch bản SCENARIOS[i % 10]. */
    public static final List<String> SCENARIOS = List.of(
            "S3MATCH",     // 0 khớp hoàn toàn
            "S3PRICE",     // 1 lệch giá +5%        -> PRICE_VARIANCE
            "S3QTY",       // 2 lệch số lượng +15%  -> QTY_VARIANCE
            "S3AMOUNT",    // 3 giá +0.9%, thành tiền vượt ngưỡng -> AMOUNT_VARIANCE
            "S3NOGRN",     // 4 chưa có GRN         -> MISSING_GRN
            "S3VAT",       // 5 thuế suất HĐ 10%, PO 8% -> TAX_RATE_MISMATCH
            "S3WRONGMST",  // 6 sai MST (HĐ chưa có cột MST nên chỉ đánh dấu bằng series)
            "S3NOPO",      // 7 không có PO         -> MISSING_PO
            "S3CURRENCY",  // 8 HĐ USD, PO VND      -> CURRENCY_MISMATCH
            "S3CAPACITY"   // 9 số lượng HĐ vượt PO -> vượt hạn mức
    );

    private static final int SUPPLIER_COUNT = 10;

    private final JdbcTemplate jdbcTemplate;
    private final SupplierRepository supplierRepository;
    private final PurchaseOrderService purchaseOrderService;
    private final GoodsReceiptRepository goodsReceiptRepository;
    private final InvoiceRepository invoiceRepository;
    private final CapacityAllocationService capacityAllocationService;

    @Override
    public void run(ApplicationArguments args) {
        Integer existing = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM purchase_order WHERE po_number LIKE ?", Integer.class, PO_PREFIX + "%");
        if (existing != null && existing > 0) {
            log.info("Seed batch 3 đã có ({} PO), bỏ qua", existing);
            return;
        }

        List<Supplier> suppliers = new ArrayList<>();
        for (int i = 1; i <= SUPPLIER_COUNT; i++) {
            suppliers.add(supplierRepository.saveAndFlush(new Supplier(
                    String.format("SEED3-SUP-%02d", i),
                    "Nhà cung cấp mẫu đợt 3 số " + i,
                    String.format("70000000%02d", i),
                    "Địa chỉ mẫu " + i)));
        }

        for (int i = 0; i < TOTAL_INVOICES; i++) {
            seedOne(i, suppliers.get(i % SUPPLIER_COUNT));
        }
        log.info("Seed batch 3: đã tạo {} hóa đơn mẫu", TOTAL_INVOICES);
    }

    private void seedOne(int index, Supplier supplier) {
        String scenario = SCENARIOS.get(index % SCENARIOS.size());
        String itemCode = "SEED3-ITEM-" + String.format("%03d", index);
        BigDecimal poQty = bd("100");
        BigDecimal poPrice = bd("100000");
        BigDecimal poVat = scenario.equals("S3VAT") ? bd("0.0800") : bd("0.1000");

        PurchaseOrder po = new PurchaseOrder(PO_PREFIX + String.format("%04d", index), supplier.getId(),
                LocalDate.of(2026, 11, 1).plusDays(index % 20), com.tmw.backend.purchaseorder.CurrencyCode.VND);
        po.addLine(new PurchaseOrderLine(1, itemCode, "Hàng mẫu " + index, poQty, poPrice, poVat));
        po = purchaseOrderService.createOrder(po);
        UUID poId = po.getId();
        PurchaseOrderLine poLine = po.getLines().get(0);

        if (!scenario.equals("S3NOGRN") && !scenario.equals("S3NOPO")) {
            GoodsReceipt grn = new GoodsReceipt(String.format("SEED3-GRN-%04d", index), poId,
                    LocalDate.of(2026, 11, 5).plusDays(index % 20), "Nhập kho mẫu", null);
            grn.addLine(new GoodsReceiptLine(poLine.getId(), poQty, null), poId);
            goodsReceiptRepository.saveAndFlush(grn);
            capacityAllocationService.addReceived(poLine.getId(), poQty,
                    poQty.multiply(poPrice).setScale(4, RoundingMode.HALF_UP));
        }

        BigDecimal qty = poQty;
        BigDecimal price = poPrice;
        BigDecimal vat = bd("0.1000");
        CurrencyCode currency = CurrencyCode.VND;
        UUID invoicePoId = poId;
        UUID invoicePoLineId = poLine.getId();
        switch (scenario) {
            case "S3PRICE" -> price = bd("105000");
            case "S3QTY" -> qty = bd("115");
            case "S3AMOUNT" -> price = bd("100900");
            case "S3NOPO" -> {
                invoicePoId = null;
                invoicePoLineId = null;
            }
            case "S3CURRENCY" -> currency = CurrencyCode.USD;
            case "S3CAPACITY" -> qty = bd("150");
            default -> { }
        }

        Invoice invoice = new Invoice(supplier.getId(), invoicePoId, scenario,
                String.format("%07d", 3000000 + index), LocalDate.of(2026, 11, 22).plusDays(index % 20),
                currency, null);
        invoice.addLine(new InvoiceLine(1, invoicePoLineId, itemCode, "Hàng mẫu " + index, qty, price, vat));
        invoice.recalculateTotals();
        invoiceRepository.saveAndFlush(invoice);
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v).setScale(4, RoundingMode.HALF_UP);
    }
}
