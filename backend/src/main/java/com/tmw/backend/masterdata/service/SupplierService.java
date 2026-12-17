package com.tmw.backend.masterdata.service;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.tmw.backend.masterdata.api.SupplierInfo;
import com.tmw.backend.audit.api.AuditContextHolder;
import com.tmw.backend.audit.api.AuditSnapshotProvider;
import com.tmw.backend.audit.api.Audited;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.common.etag.IfMatchContext;
import com.tmw.backend.common.pagination.CursorCodec;
import com.tmw.backend.common.pagination.CursorResponse;
import com.tmw.backend.masterdata.dto.SupplierRequest;
import com.tmw.backend.masterdata.dto.SupplierResponse;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.masterdata.api.SupplierApi;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class SupplierService implements SupplierApi {

    private static final Sort ORDER = Sort.by(Sort.Direction.ASC, "createdAt", "id");

    private final SupplierRepository repository;
    private final AuditSnapshotProvider snapshotMapper;

    @Override
    @Transactional(readOnly = true)
    public boolean existsById(UUID supplierId) {
        return repository.existsById(supplierId);
    }
    @Override
    @Transactional(readOnly = true)
    public Optional<SupplierInfo> findById(UUID supplierId) {
        return repository.findById(supplierId)
                .map(s -> new SupplierInfo(s.getId(), s.getTaxCode()));
    }
    @Transactional
    @Audited(entityType = "SUPPLIER", action = "CREATE")
    public Supplier create(SupplierRequest request) {
        return createInternal(request);
    }

    @Transactional
    @Audited(entityType = "SUPPLIER", action = "CREATE", entityId = "#result.id()")
    public SupplierResponse createAndReturnDto(SupplierRequest request) {
        return SupplierResponse.from(createInternal(request));
    }

    @Transactional
    @Audited(entityType = "SUPPLIER", action = "UPDATE", entityId = "#supplierId")
    public SupplierResponse update(UUID supplierId, SupplierRequest request) {
        Supplier supplier = repository.findById(supplierId).orElseThrow(() ->
                new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Không tìm thấy nhà cung cấp: " + supplierId));

        Long currentVersion = supplier.getVersion() != null ? supplier.getVersion().longValue() : null;
        IfMatchContext.verifyVersion(currentVersion);

        String newTaxCode = request.taxCode().trim();
        if (!supplier.getTaxCode().equals(newTaxCode) && repository.existsByTaxCode(newTaxCode)) {
            throw new BusinessException(ErrorCode.DUPLICATE_RESOURCE, "Mã số thuế đã tồn tại: " + newTaxCode);
        }

        AuditContextHolder.setManualBeforeSnapshot(
                snapshotMapper.toSnapshotMap(SupplierResponse.from(supplier))
        );

        supplier.update(request.name(), newTaxCode, request.address());

        try {
            Supplier saved = repository.saveAndFlush(supplier);
            return SupplierResponse.from(saved);
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(
                    ErrorCode.DUPLICATE_RESOURCE,
                    "Mã số thuế nhà cung cấp đã tồn tại"
            );
        }
    }

    @Transactional(readOnly = true)
    public Supplier get(UUID id) {
        return repository.findById(id).orElseThrow(() ->
                new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Không tìm thấy nhà cung cấp: " + id));
    }

    @Transactional(readOnly = true)
    public CursorResponse<SupplierResponse> list(String taxCode, Integer limit, String cursor) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        Specification<Supplier> spec = (root, query, cb) -> cb.conjunction();

        if (taxCode != null && !taxCode.isBlank()) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("taxCode"), taxCode.trim()));
        }

        if (cursor != null && !cursor.isBlank()) {
            CursorCodec.CompositeCursor c = CursorCodec.decodeCompositeCursor(cursor);
            spec = spec.and((root, query, cb) -> cb.or(
                    cb.greaterThan(root.get("createdAt"), c.timestamp()),
                    cb.and(
                            cb.equal(root.get("createdAt"), c.timestamp()),
                            cb.greaterThan(root.get("id"), c.id())
                    )
            ));
        }

        List<Supplier> rows = repository.findBy(spec, q -> q.sortBy(ORDER).limit(normalizedLimit + 1).all());
        List<SupplierResponse> dtoRows = rows.stream().map(SupplierResponse::from).toList();

        return CursorResponse.of(
                dtoRows,
                normalizedLimit,
                item -> CursorCodec.encodeCompositeCursor(item.createdAt(), item.id())
        );
    }

    private Supplier createInternal(SupplierRequest request) {
        String code = request.code().trim().toUpperCase(Locale.ROOT);
        String taxCode = request.taxCode().trim();
        String name = request.name().trim();
        String address = (request.address() == null || request.address().isBlank())
                ? null
                : request.address().trim();

        if (repository.existsByTaxCode(taxCode)) {
            throw new BusinessException(ErrorCode.DUPLICATE_RESOURCE, "Mã số thuế đã tồn tại: " + taxCode);
        }
        if (repository.existsByCodeIgnoreCase(code)) {
            throw new BusinessException(ErrorCode.DUPLICATE_RESOURCE, "Mã nhà cung cấp đã tồn tại: " + code);
        }

        try {
            return repository.saveAndFlush(new Supplier(code, name, taxCode, address));
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(
                    ErrorCode.DUPLICATE_RESOURCE,
                    "Mã số thuế hoặc mã nhà cung cấp đã tồn tại"
            );
        }
    }
 

}