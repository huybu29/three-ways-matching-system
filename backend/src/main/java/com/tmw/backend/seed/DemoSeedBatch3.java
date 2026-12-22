package com.tmw.backend.seed;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.goodsreceipt.entity.GoodsReceipt;
import com.tmw.backend.goodsreceipt.entity.GoodsReceiptLine;
import com.tmw.backend.goodsreceipt.repository.GoodsReceiptRepository;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.masterdata.api.TaxCheckApi;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.matchexception.api.CreateMatchExceptionCommand;
import com.tmw.backend.matchexception.api.ExceptionDetailsStandard;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.purchaseorder.entity.PurchaseOrder;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.seed.batch3.enabled", havingValue = "true")
public class DemoSeedBatch3 implements ApplicationRunner {

    public static final int TOTAL_INVOICES = 204;
    public static final String PO_PREFIX = "SEED3-PO-";
    public static final String WRONG_TAX_CODE = "9999999999";

    public static final List<String> SCENARIOS = List.of(
            "S3MATCH",
            "S3PRICE",
            "S3QTY",
            "S3AMOUNT",
            "S3NOGRN",
            "S3VAT",
            "S3WRONGMST",
            "S3NOPO",
            "S3CURRENCY",
            "S3CAPACITY",
            "S3DUP",
            "S3NOCAND"
    );

    private static final int SUPPLIER_COUNT = 10;

    private final JdbcTemplate jdbcTemplate;
    private final SupplierRepository supplierRepository;
    private final PurchaseOrderService purchaseOrderService;
    private final GoodsReceiptRepository goodsReceiptRepository;
    private final InvoiceRepository invoiceRepository;
    private final CapacityAllocationService capacityAllocationService;
    private final ExceptionFactoryService exceptionFactoryService;
    private final TaxCheckApi taxCheckApi;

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
        log.info("Seed batch 3: đã tạo {} hóa đơn mẫu bao phủ {} kịch bản", TOTAL_INVOICES, SCENARIOS.size());
    }

    private void seedOne(int index, Supplier supplier) {
        String scenario = SCENARIOS.get(index % SCENARIOS.size());
        String itemCode = "SEED3-ITEM-" + String.format("%03d", index);
        BigDecimal poQty = bd("100");
        BigDecimal poPrice = bd("100000");
        BigDecimal poVat = scenario.equals("S3VAT") ? bd("0.0800") : bd("0.1000");

        UUID poId = null;
        PurchaseOrderLine poLine = null;
        if (!scenario.equals("S3NOCAND")) {
            PurchaseOrder po = new PurchaseOrder(PO_PREFIX + String.format("%04d", index), supplier.getId(),
                    LocalDate.of(2026, 11, 1).plusDays(index % 20), com.tmw.backend.purchaseorder.CurrencyCode.VND);
            po.addLine(new PurchaseOrderLine(1, itemCode, "Hàng mẫu " + index, poQty, poPrice, poVat));
            po = purchaseOrderService.createOrder(po);
            poId = po.getId();
            poLine = po.getLines().get(0);

            if (!scenario.equals("S3NOGRN") && !scenario.equals("S3NOPO")) {
                GoodsReceipt grn = new GoodsReceipt(String.format("SEED3-GRN-%04d", index), poId,
                        LocalDate.of(2026, 11, 5).plusDays(index % 20), "Nhập kho mẫu", null);
                grn.addLine(new GoodsReceiptLine(poLine.getId(), poQty, null), poId);
                goodsReceiptRepository.saveAndFlush(grn);
                capacityAllocationService.addReceived(poLine.getId(), poQty,
                        poQty.multiply(poPrice).setScale(4, RoundingMode.HALF_UP));
            }
        }

        BigDecimal qty = poQty;
        BigDecimal price = poPrice;
        BigDecimal vat = bd("0.1000");
        CurrencyCode currency = CurrencyCode.VND;
        UUID invoicePoId = poId;
        UUID invoicePoLineId = poLine != null ? poLine.getId() : null;
        String invoiceTaxCode = supplier.getTaxCode();

        switch (scenario) {
            case "S3PRICE" -> price = bd("105000");
            case "S3QTY" -> qty = bd("115");
            case "S3AMOUNT" -> price = bd("100900");
            case "S3WRONGMST" -> invoiceTaxCode = WRONG_TAX_CODE;
            case "S3NOPO", "S3NOCAND" -> {
                invoicePoId = null;
                invoicePoLineId = null;
            }
            case "S3CURRENCY" -> currency = CurrencyCode.USD;
            case "S3CAPACITY" -> qty = bd("150");
            default -> {
            }
        }

        String invoiceNumber = String.format("%07d", 3000000 + index);
        Invoice invoice = new Invoice(supplier.getId(), invoicePoId, scenario,
                invoiceNumber, LocalDate.of(2026, 11, 22).plusDays(index % 20),
                currency, null);
        invoice.assignSupplierTaxCode(invoiceTaxCode);
        invoice.addLine(new InvoiceLine(1, invoicePoLineId, itemCode, "Hàng mẫu " + index, qty, price, vat));
        invoice.recalculateTotals();
        invoice = invoiceRepository.saveAndFlush(invoice);

        InvoiceLine invLine = invoice.getLines().get(0);
        recordScenarioException(scenario, supplier, invoice, invLine, poId, poLine, poQty, poPrice, poVat, qty, price, vat, itemCode, invoiceNumber);
    }

    private void recordScenarioException(
            String scenario,
            Supplier supplier,
            Invoice invoice,
            InvoiceLine invLine,
            UUID poId,
            PurchaseOrderLine poLine,
            BigDecimal poQty,
            BigDecimal poPrice,
            BigDecimal poVat,
            BigDecimal qty,
            BigDecimal price,
            BigDecimal vat,
            String itemCode,
            String invoiceNumber
    ) {
        UUID poLineId = poLine != null ? poLine.getId() : null;
        BigDecimal expectedAmount = poQty.multiply(poPrice).setScale(4, RoundingMode.HALF_UP);
        BigDecimal actualAmount = qty.multiply(price).setScale(4, RoundingMode.HALF_UP);

        switch (scenario) {
            case "S3PRICE" -> exceptionFactoryService.createOrGetOpen(new CreateMatchExceptionCommand(
                    invoice.getId(), invLine.getId(), poLineId, null,
                    ExceptionType.PRICE_VARIANCE,
                    "Chênh lệch đơn giá (5.0000%) vượt ngưỡng cho phép",
                    ExceptionDetailsStandard.varianceDetails(
                            "PRICE", poPrice, price, price.subtract(poPrice), bd("5"), bd("1.5"), null)));
            case "S3QTY" -> exceptionFactoryService.createOrGetOpen(new CreateMatchExceptionCommand(
                    invoice.getId(), invLine.getId(), poLineId, null,
                    ExceptionType.QTY_VARIANCE,
                    "Chênh lệch số lượng (15.0000%) vượt ngưỡng cho phép",
                    ExceptionDetailsStandard.varianceDetails(
                            "QUANTITY", poQty, qty, qty.subtract(poQty), bd("15"), bd("2"), null)));
            case "S3AMOUNT" -> exceptionFactoryService.createOrGetOpen(new CreateMatchExceptionCommand(
                    invoice.getId(), invLine.getId(), poLineId, null,
                    ExceptionType.AMOUNT_VARIANCE,
                    "Chênh lệch thành tiền (90000.0000) vượt ngưỡng cho phép",
                    ExceptionDetailsStandard.varianceDetails(
                            "AMOUNT", expectedAmount, actualAmount, actualAmount.subtract(expectedAmount), null, bd("10000"), null)));
            case "S3NOGRN" -> exceptionFactoryService.createOrGetOpen(new CreateMatchExceptionCommand(
                    invoice.getId(), invLine.getId(), poLineId, null,
                    ExceptionType.MISSING_GRN,
                    "Chính sách yêu cầu đối chiếu 3 chiều nhưng chưa có phiếu nhập kho (GRN)",
                    ExceptionDetailsStandard.missingGrnDetails(poId, poLineId, qty, bd("0"), bd("0"))));
            case "S3VAT", "S3WRONGMST" -> taxCheckApi.checkAndRecord(
                    invoice.getId(), null, supplier.getId(), invoice.getSupplierTaxCode(),
                    List.of(new TaxCheckApi.LineVat(invLine.getId(), poLineId, vat, poVat)));
            case "S3NOPO" -> exceptionFactoryService.createOrGetOpen(new CreateMatchExceptionCommand(
                    invoice.getId(), invLine.getId(), null, null,
                    ExceptionType.MISSING_PO,
                    "Hóa đơn " + scenario + "-" + invoiceNumber + " chưa liên kết đơn đặt hàng (PO)",
                    ExceptionDetailsStandard.missingPoDetails(supplier.getId(), scenario + "-" + invoiceNumber, itemCode, qty)));
            case "S3CURRENCY" -> exceptionFactoryService.createOrGetOpen(new CreateMatchExceptionCommand(
                    invoice.getId(), null, null, null,
                    ExceptionType.CURRENCY_MISMATCH,
                    "Loại tiền tệ hóa đơn (USD) không khớp với đơn đặt hàng (VND)",
                    ExceptionDetailsStandard.taxMismatchDetails("currency", "VND", "USD")));
            case "S3CAPACITY" -> exceptionFactoryService.createOrGetOpen(new CreateMatchExceptionCommand(
                    invoice.getId(), invLine.getId(), poLineId, null,
                    ExceptionType.CAPACITY_EXCEEDED,
                    "Số lượng hóa đơn (150.0000) vượt hạn mức dòng PO (100.0000)",
                    Map.of(
                            "schema_version", "1.0",
                            "category", "CAPACITY",
                            "requested_qty", qty,
                            "ordered_qty", poQty
                    )));
            case "S3DUP" -> exceptionFactoryService.createOrGetOpen(new CreateMatchExceptionCommand(
                    invoice.getId(), null, null, null,
                    ExceptionType.DUPLICATE_INVOICE,
                    "Phát hiện hóa đơn trùng lặp MST=" + supplier.getTaxCode() + ", số=" + scenario + "-" + invoiceNumber,
                    Map.of(
                            "schema_version", "1.0",
                            "category", "DUPLICATE",
                            "supplier_tax_code", supplier.getTaxCode(),
                            "invoice_series", scenario,
                            "invoice_number", invoiceNumber
                    )));
            case "S3NOCAND" -> exceptionFactoryService.createOrGetOpen(new CreateMatchExceptionCommand(
                    invoice.getId(), invLine.getId(), null, null,
                    ExceptionType.NO_CANDIDATE_PO,
                    "Không tìm thấy PO ứng viên phù hợp cho mã hàng " + itemCode,
                    ExceptionDetailsStandard.missingPoDetails(supplier.getId(), scenario + "-" + invoiceNumber, itemCode, qty)));
            default -> {
            }
        }
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v).setScale(4, RoundingMode.HALF_UP);
    }
}