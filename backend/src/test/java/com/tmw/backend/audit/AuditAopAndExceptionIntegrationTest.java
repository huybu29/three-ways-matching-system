package com.tmw.backend.audit;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.tmw.backend.audit.api.AuditContext;
import com.tmw.backend.audit.api.AuditContextHolder;
import com.tmw.backend.audit.entity.AuditLog;
import com.tmw.backend.audit.repository.AuditLogRepository;
import com.tmw.backend.common.enums.CurrencyCode;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.common.etag.IfMatchContext;
import com.tmw.backend.goodsreceipt.dto.CreateGoodsReceiptRequest;
import com.tmw.backend.goodsreceipt.dto.GoodsReceiptLineRequest;
import com.tmw.backend.goodsreceipt.dto.GoodsReceiptResponse;
import com.tmw.backend.goodsreceipt.service.GoodsReceiptService;
import com.tmw.backend.invoice.dto.CreateInvoiceRequest;
import com.tmw.backend.invoice.dto.InvoiceLineRequest;
import com.tmw.backend.invoice.dto.InvoiceResponse;
import com.tmw.backend.invoice.dto.VoidInvoiceRequest;
import com.tmw.backend.invoice.service.InvoiceService;
import com.tmw.backend.masterdata.dto.SupplierRequest;
import com.tmw.backend.masterdata.dto.SupplierResponse;
import com.tmw.backend.masterdata.dto.TolerancePolicyRequest;
import com.tmw.backend.masterdata.dto.TolerancePolicyResponse;
import com.tmw.backend.masterdata.service.SupplierService;
import com.tmw.backend.masterdata.service.TolerancePolicyService;
import com.tmw.backend.matchexception.api.CreateMatchExceptionCommand;
import com.tmw.backend.matchexception.api.ExceptionDetailsStandard;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionDto;
import com.tmw.backend.matchexception.repository.MatchExceptionRepository;
import com.tmw.backend.purchaseorder.dto.CreatePurchaseOrderRequest;
import com.tmw.backend.purchaseorder.dto.PurchaseOrderLineRequest;
import com.tmw.backend.purchaseorder.dto.PurchaseOrderResponse;
import com.tmw.backend.purchaseorder.service.PurchaseOrderService;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
class AuditAopAndExceptionIntegrationTest {

    private static final String EXPECTED_VERSION_ATTR = IfMatchContext.class.getName() + ".EXPECTED_VERSION";

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void registerPgProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private SupplierService supplierService;

    @Autowired
    private TolerancePolicyService policyService;

    @Autowired
    private PurchaseOrderService purchaseOrderService;

    @Autowired
    private GoodsReceiptService goodsReceiptService;

    @Autowired
    private InvoiceService invoiceService;

    @Autowired
    private ExceptionFactoryService exceptionFactoryService;

    @Autowired
    private MatchExceptionRepository matchExceptionRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    private UUID actorId;

    @BeforeEach
    void setUp() {
        actorId = UUID.randomUUID();
        AuditContextHolder.setContext(new AuditContext(
                actorId,
                List.of("ADMIN", "MATCHER"),
                "req-be7-" + UUID.randomUUID(),
                "10.0.0.15"
        ));
    }

    @AfterEach
    void tearDown() {
        AuditContextHolder.clear();
        clearExpectedVersion();
    }

    @Test
    @DisplayName("AOP @Audited: chụp chính xác before_data và after_data cho CREATE, UPDATE, VOID và hóa đơn trùng bị từ chối")
    void auditedAop_capturesBeforeAndAfterSnapshotsAcrossEntities() {
        // 1. SUPPLIER: CREATE & UPDATE
        String supCode = "SUP-AUD-" + UUID.randomUUID().toString().substring(0, 6);
        String taxCode = "010" + String.format("%07d", Math.abs(supCode.hashCode() % 10_000_000));
        SupplierResponse createdSup = supplierService.createAndReturnDto(
                new SupplierRequest(supCode, "Công ty ABC Cũ", taxCode, "Quận 1, TP. HCM")
        );

        List<AuditLog> supLogsAfterCreate = auditLogRepository
                .findByEntityTypeAndEntityIdOrderByOccurredAtDesc("SUPPLIER", createdSup.id());
        assertThat(supLogsAfterCreate).hasSize(1);
        assertThat(supLogsAfterCreate.get(0).getAction()).isEqualTo("CREATE");
        assertThat(supLogsAfterCreate.get(0).getBeforeData()).isNull();
        assertThat(supLogsAfterCreate.get(0).getAfterData()).containsEntry("name", "Công ty ABC Cũ");

        long supVersion = supplierService.get(createdSup.id()).getVersion().longValue();
        setExpectedVersion(supVersion);
        SupplierResponse updatedSup = supplierService.update(
                createdSup.id(),
                new SupplierRequest(supCode, "Công ty ABC Mới", taxCode, "Bình Thạnh, TP. HCM")
        );
        clearExpectedVersion();

        List<AuditLog> supLogsAfterUpdate = auditLogRepository
                .findByEntityTypeAndEntityIdOrderByOccurredAtDesc("SUPPLIER", updatedSup.id());
        assertThat(supLogsAfterUpdate).hasSize(2);
        AuditLog updateSupLog = supLogsAfterUpdate.get(0);
        assertThat(updateSupLog.getAction()).isEqualTo("UPDATE");
        assertThat(updateSupLog.getBeforeData()).containsEntry("name", "Công ty ABC Cũ");
        assertThat(updateSupLog.getBeforeData()).containsEntry("address", "Quận 1, TP. HCM");
        assertThat(updateSupLog.getAfterData()).containsEntry("name", "Công ty ABC Mới");
        assertThat(updateSupLog.getAfterData()).containsEntry("address", "Bình Thạnh, TP. HCM");

        // 2. POLICY: CREATE, UPDATE & VOID
        TolerancePolicyResponse createdPol = policyService.createAndReturnDto(new TolerancePolicyRequest(
                "Policy Test " + supCode,
                createdSup.id(),
                null,
                null,
                null,
                "2.0000",
                "1.5000",
                "5000.0000",
                true,
                false,
                true
        ));

        setExpectedVersion(createdPol.version().longValue());
        TolerancePolicyResponse updatedPol = policyService.updateAndReturnDto(
                createdPol.id(),
                new TolerancePolicyRequest(
                        "Policy Test Updated " + supCode,
                        createdSup.id(),
                        null,
                        null,
                        null,
                        "5.0000",
                        "3.0000",
                        "10000.0000",
                        true,
                        false,
                        true
                )
        );
        clearExpectedVersion();

        List<AuditLog> polLogs = auditLogRepository
                .findByEntityTypeAndEntityIdOrderByOccurredAtDesc("POLICY", updatedPol.id());
        assertThat(polLogs).hasSize(2);
        assertThat(polLogs.get(0).getAction()).isEqualTo("UPDATE");
        assertThat(polLogs.get(0).getBeforeData().get("qty_tolerance_pct").toString()).startsWith("2.0");
        assertThat(polLogs.get(0).getAfterData().get("qty_tolerance_pct").toString()).startsWith("5.0");

        setExpectedVersion(updatedPol.version().longValue());
        policyService.voidPolicy(updatedPol.id());
        clearExpectedVersion();

        AuditLog voidPolLog = auditLogRepository
                .findByEntityTypeAndEntityIdOrderByOccurredAtDesc("POLICY", updatedPol.id())
                .get(0);
        assertThat(voidPolLog.getAction()).isEqualTo("VOID");
        assertThat(voidPolLog.getBeforeData()).containsEntry("is_active", true);
        assertThat(voidPolLog.getAfterData()).containsEntry("is_active", false);

        // 3. PURCHASE_ORDER (CREATE & VOID/CLOSE) & GOODS_RECEIPT (CREATE)
        PurchaseOrderResponse po = purchaseOrderService.create(new CreatePurchaseOrderRequest(
                "PO-AUD-" + UUID.randomUUID().toString().substring(0, 6),
                createdSup.id(),
                LocalDate.of(2026, 11, 1),
                com.tmw.backend.purchaseorder.CurrencyCode.VND,
                List.of(new PurchaseOrderLineRequest(
                        1, "ITEM-01", "Hàng hóa",
                        new BigDecimal("10"), new BigDecimal("100000"), new BigDecimal("0.10")
                ))
        ));
        assertThat(auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtDesc("PURCHASE_ORDER", po.id()))
                .hasSize(1);

        GoodsReceiptResponse grn = goodsReceiptService.create(new CreateGoodsReceiptRequest(
                "GRN-AUD-" + UUID.randomUUID().toString().substring(0, 6),
                po.id(),
                LocalDate.of(2026, 11, 2),
                "Nhập kho kiểm thử",
                List.of(new GoodsReceiptLineRequest(po.lines().get(0).id(), new BigDecimal("10"), null))
        ));
        assertThat(auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtDesc("GOODS_RECEIPT", grn.id()))
                .hasSize(1);

        setExpectedVersion(po.version());
        purchaseOrderService.close(po.id());
        clearExpectedVersion();
        AuditLog voidPoLog = auditLogRepository
                .findByEntityTypeAndEntityIdOrderByOccurredAtDesc("PURCHASE_ORDER", po.id())
                .get(0);
        assertThat(voidPoLog.getAction()).isEqualTo("VOID");
        assertThat(voidPoLog.getBeforeData()).containsEntry("status", "OPEN");
        assertThat(voidPoLog.getAfterData()).containsEntry("status", "CLOSED");

        // 4. INVOICE: CREATE, DUPLICATE REJECTED (409 + Audit), và VOID
        CreateInvoiceRequest invReq = new CreateInvoiceRequest(
                createdSup.id(),
                po.id(),
                "1C26TAA",
                "INV-AUD-" + UUID.randomUUID().toString().substring(0, 6),
                LocalDate.of(2026, 11, 5),
                CurrencyCode.VND,
                new BigDecimal("1000000"),
                new BigDecimal("100000"),
                new BigDecimal("1100000"),
                List.of(new InvoiceLineRequest(
                        1, po.lines().get(0).id(), "ITEM-01", "Hàng hóa",
                        new BigDecimal("10"), new BigDecimal("100000"), new BigDecimal("0.10")
                ))
        );
        InvoiceResponse createdInv = invoiceService.create(invReq);

        // Gửi trùng hóa đơn -> ném 409 DUPLICATE_INVOICE nhưng vẫn ghi nhận REJECT_DUPLICATE trong audit_logs
        assertThatThrownBy(() -> invoiceService.create(invReq))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.DUPLICATE_INVOICE);

        List<AuditLog> invLogsAfterDup = auditLogRepository
                .findByEntityTypeAndEntityIdOrderByOccurredAtDesc("INVOICE", createdInv.id());
        assertThat(invLogsAfterDup).hasSize(2);
        assertThat(invLogsAfterDup.get(0).getAction()).isEqualTo("REJECT_DUPLICATE");

        // Void hóa đơn -> chụp before status=RECEIVED và after status=VOID
        setExpectedVersion(createdInv.version());
        invoiceService.voidInvoice(createdInv.id(), new VoidInvoiceRequest("Sai thông tin thuế suất"));
        clearExpectedVersion();

        AuditLog voidInvLog = auditLogRepository
                .findByEntityTypeAndEntityIdOrderByOccurredAtDesc("INVOICE", createdInv.id())
                .get(0);
        assertThat(voidInvLog.getAction()).isEqualTo("VOID");
        assertThat(voidInvLog.getBeforeData()).containsEntry("status", "RECEIVED");
        assertThat(voidInvLog.getAfterData()).containsEntry("status", "VOID");
        assertThat(voidInvLog.getAfterData()).containsEntry("status_reason", "Sai thông tin thuế suất");
    }

    @Test
    @DisplayName("Transaction Rollback: khi thao tác @Audited lỗi giữa chừng, AuditLog phải rollback theo transaction")
    void auditedAop_rollsBackAuditLogWhenBusinessTransactionFails() {
        long auditCountBefore = auditLogRepository.count();

        // Cố tình truyền mã số thuế sai định dạng khi tạo Supplier -> ném VALIDATION_ERROR
        assertThatThrownBy(() -> supplierService.createAndReturnDto(
                new SupplierRequest("SUP-FAIL", "NCC Lỗi", "INVALID-TAX", "TP. HCM")
        ))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        // Thử void hóa đơn không tồn tại -> ném NOT_FOUND
        UUID nonExistentInvoiceId = UUID.randomUUID();
        setExpectedVersion(0L);
        assertThatThrownBy(() -> invoiceService.voidInvoice(
                nonExistentInvoiceId,
                new VoidInvoiceRequest("Test rollback")
        ))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.NOT_FOUND);

        assertThat(auditLogRepository.count()).isEqualTo(auditCountBefore);
    }

    @Test
    @DisplayName("ExceptionFactoryService: chống trùng ngoại lệ OPEN cùng loại cùng đối tượng và đóng tự động sau khi khớp")
    void exceptionFactoryService_deduplicatesOpenExceptionsAndAutoCloses() {
        UUID invoiceId = UUID.randomUUID();
        UUID invoiceLineId = UUID.randomUUID();
        UUID poLineId = UUID.randomUUID();

        CreateMatchExceptionCommand cmd1 = new CreateMatchExceptionCommand(
                invoiceId,
                invoiceLineId,
                poLineId,
                UUID.randomUUID(),
                ExceptionType.PRICE_VARIANCE,
                "Đơn giá lệch 5% so với PO",
                ExceptionDetailsStandard.varianceDetails(
                        "PRICE",
                        new BigDecimal("100000"),
                        new BigDecimal("105000"),
                        new BigDecimal("5000"),
                        new BigDecimal("5.0000"),
                        new BigDecimal("2.0000"),
                        null
                )
        );

        MatchExceptionDto first = exceptionFactoryService.createOrGetOpen(cmd1);

        // Gọi lặp lại lần 2 với cùng (invoiceId, invoiceLineId, poLineId, PRICE_VARIANCE)
        UUID secondMatchId = UUID.randomUUID();
        MatchExceptionDto second = exceptionFactoryService.createOrGetOpen(new CreateMatchExceptionCommand(
                invoiceId,
                invoiceLineId,
                poLineId,
                secondMatchId,
                ExceptionType.PRICE_VARIANCE,
                "Đơn giá lệch 5% (chạy lại lần 2)",
                cmd1.details()
        ));

        // Trả về đúng bản ghi cũ, không tạo bản ghi trùng
        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.matchId()).isEqualTo(secondMatchId);
        assertThat(matchExceptionRepository.findAllByInvoiceIdAndStatus(invoiceId, ExceptionStatus.OPEN))
                .hasSize(1);

        // Đóng tự động khi đối chiếu thành công
        int closedCount = exceptionFactoryService.autoCloseOpenExceptions(invoiceId, actorId, "Đã điều chỉnh đơn giá");
        assertThat(closedCount).isEqualTo(1);
        assertThat(matchExceptionRepository.findAllByInvoiceIdAndStatus(invoiceId, ExceptionStatus.OPEN))
                .isEmpty();
    }

    private void setExpectedVersion(long version) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        ServletRequestAttributes attrs = new ServletRequestAttributes(request);
        attrs.setAttribute(EXPECTED_VERSION_ATTR, version, RequestAttributes.SCOPE_REQUEST);
        RequestContextHolder.setRequestAttributes(attrs);
    }

    private void clearExpectedVersion() {
        RequestContextHolder.resetRequestAttributes();
    }
}