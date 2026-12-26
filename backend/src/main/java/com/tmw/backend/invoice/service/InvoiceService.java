package com.tmw.backend.invoice.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.audit.api.AuditContextHolder;
import com.tmw.backend.audit.api.AuditSnapshotProvider;
import com.tmw.backend.audit.api.Audited;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.common.etag.IfMatchContext;
import com.tmw.backend.common.pagination.CursorCodec;
import com.tmw.backend.common.pagination.CursorResponse;
import com.tmw.backend.identity.api.AuthenticatedUser;
import com.tmw.backend.invoice.api.InvoiceApi;
import com.tmw.backend.invoice.api.InvoiceInfo;
import com.tmw.backend.invoice.api.InvoiceLineInfo;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.invoice.api.InvoiceVoidingEvent;
import com.tmw.backend.invoice.dto.CreateInvoiceRequest;
import com.tmw.backend.invoice.dto.InvoiceLineRequest;
import com.tmw.backend.invoice.dto.InvoiceResponse;
import com.tmw.backend.invoice.dto.VoidInvoiceRequest;
import com.tmw.backend.invoice.entity.Invoice;
import com.tmw.backend.invoice.entity.InvoiceLine;
import com.tmw.backend.invoice.repository.InvoiceRepository;
import com.tmw.backend.masterdata.api.SupplierApi;
import com.tmw.backend.masterdata.api.SupplierInfo;
import com.tmw.backend.matchexception.api.CreateMatchExceptionCommand;
import com.tmw.backend.matchexception.api.ExceptionDetailsStandard;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.purchaseorder.api.PurchaseOrderApi;
import com.tmw.backend.purchaseorder.api.PurchaseOrderInfo;
import com.tmw.backend.purchaseorder.api.PurchaseOrderLineInfo;

@Service
public class InvoiceService implements InvoiceApi {

    private static final Sort ORDER = Sort.by(Sort.Direction.DESC, "createdAt", "id");

    private final InvoiceRepository invoiceRepository;
    private final SupplierApi supplierApi;
    private final PurchaseOrderApi purchaseOrderApi;
    private final InvoiceStateMachine stateMachine;
    private final RejectedInvoiceAuditRecorder rejectedAuditRecorder;
    private final ExceptionFactoryService exceptionFactoryService;
    private final AuditSnapshotProvider snapshotMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final BigDecimal roundingTolerance;

    public InvoiceService(
            InvoiceRepository invoiceRepository,
            SupplierApi supplierApi,
            PurchaseOrderApi purchaseOrderApi,
            InvoiceStateMachine stateMachine,
            RejectedInvoiceAuditRecorder rejectedAuditRecorder,
            ExceptionFactoryService exceptionFactoryService,
            AuditSnapshotProvider snapshotMapper,
            ApplicationEventPublisher eventPublisher,
            @Value("${app.invoice.rounding-tolerance:1.0000}") BigDecimal roundingTolerance
    ) {
        this.invoiceRepository = invoiceRepository;
        this.supplierApi = supplierApi;
        this.purchaseOrderApi = purchaseOrderApi;
        this.stateMachine = stateMachine;
        this.rejectedAuditRecorder = rejectedAuditRecorder;
        this.exceptionFactoryService = exceptionFactoryService;
        this.snapshotMapper = snapshotMapper;
        this.eventPublisher = eventPublisher;
        this.roundingTolerance = roundingTolerance != null
                ? roundingTolerance.setScale(4, RoundingMode.HALF_UP)
                : new BigDecimal("1.0000");
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<InvoiceInfo> findById(UUID invoiceId) {
        return invoiceRepository.findById(invoiceId)
                .map(inv -> new InvoiceInfo(
                        inv.getId(),
                        inv.getSupplierId(),
                        inv.getInvoiceSeries(),
                        inv.getInvoiceNumber(),
                        inv.getStatus(),
                        inv.getCreatedBy(),
                        inv.getCurrency(),
                        inv.getVatAmount(),
                        inv.getTotal(),
                        inv.getSupplierTaxCode()
                ));
    }

    @Override
    @Transactional(readOnly = true)
    public List<InvoiceLineInfo> findLinesByInvoiceId(UUID invoiceId) {
        if (invoiceId == null) {
            return List.of();
        }
        return invoiceRepository.findWithLinesById(invoiceId)
                .map(invoice -> invoice.getLines().stream()
                        .map(line -> new InvoiceLineInfo(
                                line.getId(),
                                line.getLineNo(),
                                line.getItemCode(),
                                line.getUnitPrice(),
                                line.getUnmatchedQty(),
                                line.getVatRate()
                        ))
                        .toList())
                .orElseGet(List::of);
    }

    @Override
    @Transactional(readOnly = true)
    public void assertFullyMatched(UUID invoiceId) {
        String unmatchedLines = findLinesByInvoiceId(invoiceId).stream()
                .filter(line -> line.unmatchedQty().signum() > 0)
                .sorted(Comparator.comparing(InvoiceLineInfo::lineNo))
                .map(line -> String.format(
                        "dòng %d còn %s",
                        line.lineNo(), line.unmatchedQty().stripTrailingZeros().toPlainString()
                ))
                .collect(Collectors.joining(", "));
        if (!unmatchedLines.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    String.format(
                            "Hóa đơn %s chưa được ghép đủ số lượng (%s). "
                                    + "Hãy hủy đối chiếu và ghép lại đủ mọi dòng trước khi duyệt hoặc hạch toán",
                            invoiceId, unmatchedLines
                    )
            );
        }
    }

    @Transactional
    @Audited(action = "CREATE", entityType = "INVOICE")
    public InvoiceResponse create(CreateInvoiceRequest request) {
        SupplierInfo supplier = supplierApi.findById(request.supplierId())
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy nhà cung cấp: " + request.supplierId()
                ));

        String normalizedSeries = request.invoiceSeries().trim().toUpperCase(Locale.ROOT);
        String normalizedNumber = request.invoiceNumber().trim();

        List<Invoice> duplicates = invoiceRepository.findActiveDuplicatesByTaxCodeAndSeriesAndNumber(
                supplier.taxCode(),
                normalizedSeries,
                normalizedNumber
        );
        if (!duplicates.isEmpty()) {
            Invoice existing = duplicates.get(0);
            rejectedAuditRecorder.recordDuplicateRejected(existing.getId(), supplier.taxCode(), request);
            throw new BusinessException(
                    ErrorCode.DUPLICATE_INVOICE,
                    String.format(
                            "Hóa đơn trùng lặp: MST=%s, ký hiệu=%s, số=%s đã tồn tại trong hệ thống (id=%s)",
                            supplier.taxCode(), normalizedSeries, normalizedNumber, existing.getId()
                    )
            );
        }

        PurchaseOrderInfo referencedPo = null;
        if (request.purchaseOrderId() != null) {
            referencedPo = purchaseOrderApi.findById(request.purchaseOrderId())
                    .orElseThrow(() -> new BusinessException(
                            ErrorCode.RESOURCE_NOT_FOUND,
                            "Không tìm thấy đơn đặt hàng: " + request.purchaseOrderId()
                    ));
        }

        Set<UUID> linkedPoLineIds = request.lines().stream()
                .map(InvoiceLineRequest::poLineId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Map<UUID, PurchaseOrderLineInfo> poLinesById = linkedPoLineIds.isEmpty()
                ? Map.of()
                : purchaseOrderApi.findLinesByIds(linkedPoLineIds).stream()
                .collect(Collectors.toMap(PurchaseOrderLineInfo::id, Function.identity()));

        Invoice invoice = new Invoice(
                request.supplierId(),
                request.purchaseOrderId(),
                normalizedSeries,
                normalizedNumber,
                request.issueDate(),
                request.currency(),
                resolveCurrentUserId()
        );
        invoice.assignSupplierTaxCode(supplier.taxCode());

        for (InvoiceLineRequest lineReq : request.lines()) {
            if (lineReq.poLineId() != null) {
                PurchaseOrderLineInfo poLine = poLinesById.get(lineReq.poLineId());
                if (poLine == null) {
                    throw new BusinessException(
                            ErrorCode.RESOURCE_NOT_FOUND,
                            "Không tìm thấy dòng đơn đặt hàng (po_line_id): " + lineReq.poLineId()
                    );
                }
                if (request.purchaseOrderId() != null
                        && !request.purchaseOrderId().equals(poLine.purchaseOrderId())) {
                    throw new BusinessException(
                            ErrorCode.VALIDATION_ERROR,
                            "Dòng PO (" + lineReq.poLineId() + ") không thuộc đơn đặt hàng " + request.purchaseOrderId()
                    );
                }
            }

            InvoiceLine line = new InvoiceLine(
                    lineReq.lineNo(),
                    lineReq.poLineId(),
                    lineReq.itemCode(),
                    lineReq.description(),
                    lineReq.qty(),
                    lineReq.unitPrice(),
                    lineReq.vatRate()
            );
            invoice.addLine(line);
        }

        verifySubmittedTotals(
                request,
                invoice.getSubtotal(),
                invoice.getVatAmount(),
                invoice.getTotal()
        );

        Invoice saved = invoiceRepository.saveAndFlush(invoice);
        recordHeaderLevelExceptions(saved, referencedPo, linkedPoLineIds);

        return InvoiceResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public CursorResponse<InvoiceResponse> list(
            InvoiceStatus status,
            UUID supplierId,
            LocalDate issueDateFrom,
            LocalDate issueDateTo,
            Integer limit,
            String cursor
    ) {
        if (issueDateFrom != null && issueDateTo != null && issueDateFrom.isAfter(issueDateTo)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "issue_date_from phải nhỏ hơn hoặc bằng issue_date_to"
            );
        }

        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        Specification<Invoice> spec = (root, query, cb) -> cb.conjunction();

        if (status != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("status"), status));
        }
        if (supplierId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("supplierId"), supplierId));
        }
        if (issueDateFrom != null) {
            spec = spec.and((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("issueDate"), issueDateFrom));
        }
        if (issueDateTo != null) {
            spec = spec.and((root, query, cb) -> cb.lessThanOrEqualTo(root.get("issueDate"), issueDateTo));
        }
        if (cursor != null && !cursor.isBlank()) {
            CursorCodec.CompositeCursor c = CursorCodec.decodeCompositeCursor(cursor);
            spec = spec.and((root, query, cb) -> cb.or(
                    cb.lessThan(root.get("createdAt"), c.timestamp()),
                    cb.and(
                            cb.equal(root.get("createdAt"), c.timestamp()),
                            cb.lessThan(root.get("id"), c.id())
                    )
            ));
        }

        List<Invoice> rows = invoiceRepository.findBy(
                spec,
                q -> q.sortBy(ORDER).limit(normalizedLimit + 1).all()
        );

        List<InvoiceResponse> dtoRows = rows.stream()
                .map(InvoiceResponse::summaryFrom)
                .toList();

        return CursorResponse.of(
                dtoRows,
                normalizedLimit,
                item -> CursorCodec.encodeCompositeCursor(item.createdAt(), item.id())
        );
    }

    @Transactional(readOnly = true)
    public InvoiceResponse getById(UUID invoiceId) {
        Invoice invoice = invoiceRepository.findWithLinesById(invoiceId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy hóa đơn: " + invoiceId
                ));
        return InvoiceResponse.from(invoice);
    }

    @Transactional
    @Audited(action = "VOID", entityType = "INVOICE", entityId = "#invoiceId")
    public InvoiceResponse voidInvoice(UUID invoiceId, VoidInvoiceRequest request) {
        // Khóa trước khi so phiên bản: thao tác duyệt/hạch toán chen vào giữa phải nhận xung đột, không bị ghi đè
        invoiceRepository.findByIdForUpdateNoWait(invoiceId);
        Invoice invoice = invoiceRepository.findWithLinesById(invoiceId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy hóa đơn: " + invoiceId
                ));

        IfMatchContext.verifyVersion(invoice.getVersion());

        if (invoice.getStatus() == InvoiceStatus.POSTED) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Không thể hủy (void) hóa đơn đã hạch toán (POSTED)"
            );
        }

        AuditContextHolder.setManualBeforeSnapshot(
                snapshotMapper.toSnapshotMap(InvoiceResponse.from(invoice))
        );

        UUID actorId = resolveCurrentUserId();
        String reason = request != null ? request.reason() : null;

        // Module matching hủy đối chiếu đang hoạt động và hoàn hạn mức đồng bộ, trong cùng transaction
        eventPublisher.publishEvent(new InvoiceVoidingEvent(invoiceId, actorId, reason));

        // Listener có thể đã đưa hóa đơn về RECEIVED và xóa persistence context, nên phải đọc lại
        Invoice current = invoiceRepository.findWithLinesById(invoiceId).orElseThrow();
        stateMachine.markVoid(current, reason);
        Invoice saved = invoiceRepository.saveAndFlush(current);

        if (actorId != null) {
            exceptionFactoryService.autoCloseOpenExceptions(
                    saved.getId(),
                    actorId,
                    "Tự động đóng ngoại lệ do hóa đơn đã chuyển sang trạng thái VOID"
            );
        }

        return InvoiceResponse.from(saved);
    }

    private void recordHeaderLevelExceptions(
            Invoice saved,
            PurchaseOrderInfo referencedPo,
            Set<UUID> linkedPoLineIds
    ) {
        List<CreateMatchExceptionCommand> commands = new ArrayList<>();
        String fullInvoiceNo = saved.getInvoiceSeries() + "-" + saved.getInvoiceNumber();

        if (saved.getPurchaseOrderId() == null && linkedPoLineIds.isEmpty()) {
            commands.add(new CreateMatchExceptionCommand(
                    saved.getId(),
                    null,
                    null,
                    null,
                    ExceptionType.MISSING_PO,
                    "Hóa đơn " + fullInvoiceNo + " chưa liên kết đơn đặt hàng (PO)",
                    ExceptionDetailsStandard.missingPoDetails(
                            saved.getSupplierId(),
                            fullInvoiceNo,
                            null,
                            null
                    )
            ));
        }

        if (referencedPo != null
                && !referencedPo.currencyCode().equals(saved.getCurrency().name())) {
            commands.add(new CreateMatchExceptionCommand(
                    saved.getId(),
                    null,
                    null,
                    null,
                    ExceptionType.CURRENCY_MISMATCH,
                    String.format(
                            "Loại tiền tệ hóa đơn (%s) không khớp với đơn đặt hàng %s (%s)",
                            saved.getCurrency().name(),
                            referencedPo.poNumber(),
                            referencedPo.currencyCode()
                    ),
                    ExceptionDetailsStandard.taxMismatchDetails(
                            "currency",
                            referencedPo.currencyCode(),
                            saved.getCurrency().name()
                    )
            ));
        }

        if (!commands.isEmpty()) {
            exceptionFactoryService.createBatchIdempotent(commands);
        }
    }

    private void verifySubmittedTotals(
            CreateInvoiceRequest request,
            BigDecimal calcSubtotal,
            BigDecimal calcVatAmount,
            BigDecimal calcTotal
    ) {
        checkTolerance("subtotal", request.subtotal(), calcSubtotal);
        checkTolerance("vat_amount", request.vatAmount(), calcVatAmount);
        checkTolerance("total", request.total(), calcTotal);
    }

    private void checkTolerance(String fieldName, BigDecimal submitted, BigDecimal calculated) {
        if (submitted == null) {
            return;
        }
        BigDecimal normalizedSubmitted = submitted.setScale(4, RoundingMode.HALF_UP);
        BigDecimal diff = normalizedSubmitted.subtract(calculated).abs();
        if (diff.compareTo(roundingTolerance) > 0) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    String.format(
                            "Giá trị %s gửi lên (%s) lệch quá ngưỡng làm tròn (%s) so với tổng tính từ các dòng (%s)",
                            fieldName,
                            normalizedSubmitted.toPlainString(),
                            roundingTolerance.toPlainString(),
                            calculated.toPlainString()
                    )
            );
        }
    }

    private UUID resolveCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
            return user.id();
        }
        return null;
    }
}