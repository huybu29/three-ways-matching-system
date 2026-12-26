package com.tmw.backend.masterdata.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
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
import com.tmw.backend.masterdata.api.TolerancePolicyApi;
import com.tmw.backend.masterdata.api.TolerancePolicyInfo;
import com.tmw.backend.masterdata.config.PolicyCacheConfig;
import com.tmw.backend.masterdata.dto.TolerancePolicyRequest;
import com.tmw.backend.masterdata.dto.TolerancePolicyResponse;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.entity.TolerancePolicy;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.masterdata.repository.TolerancePolicyRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class TolerancePolicyService implements TolerancePolicyApi {

    private static final Sort ORDER = Sort.by(Sort.Direction.ASC, "createdAt", "id");
    private static final BigDecimal MAX_PERCENTAGE = new BigDecimal("100");

    private final TolerancePolicyRepository policyRepository;
    private final SupplierRepository supplierRepository;
    private final AuditSnapshotProvider snapshotMapper;

    @Override
    @Transactional(readOnly = true)
    public Optional<TolerancePolicyInfo> findInfoById(UUID policyId) {
        return policyRepository.findById(policyId)
                .map(p -> new TolerancePolicyInfo(
                        p.getId(),
                        p.isRequireGrn(),
                        p.getQtyTolerancePct(),
                        p.getPriceTolerancePct(),
                        p.getAmountToleranceAbs()
                ));
    }

    @Transactional(readOnly = true)
    public TolerancePolicy getById(UUID policyId) {
        return policyRepository.findById(policyId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy chính sách dung sai: " + policyId
                ));
    }

    /** Dựng DTO ngay trong giao dịch vì nhà cung cấp của chính sách được nạp trễ. */
    @Transactional(readOnly = true)
    public TolerancePolicyResponse getDtoById(UUID policyId) {
        return TolerancePolicyResponse.from(getById(policyId));
    }

    @Transactional
    @Audited(action = "CREATE", entityType = "POLICY")
    @CacheEvict(value = PolicyCacheConfig.TOLERANCE_POLICIES, allEntries = true)
    public TolerancePolicy create(TolerancePolicyRequest request) {
        return createInternal(request);
    }

    @Transactional
    @Audited(action = "CREATE", entityType = "POLICY", entityId = "#result.id()")
    @CacheEvict(value = PolicyCacheConfig.TOLERANCE_POLICIES, allEntries = true)
    public TolerancePolicyResponse createAndReturnDto(TolerancePolicyRequest request) {
        return TolerancePolicyResponse.from(createInternal(request));
    }

    @Transactional
    @Audited(action = "UPDATE", entityType = "POLICY", entityId = "#policyId")
    @CacheEvict(value = PolicyCacheConfig.TOLERANCE_POLICIES, allEntries = true)
    public TolerancePolicy update(UUID policyId, TolerancePolicyRequest request) {
        return updateInternal(policyId, request);
    }

    @Transactional
    @Audited(action = "UPDATE", entityType = "POLICY", entityId = "#policyId")
    @CacheEvict(value = PolicyCacheConfig.TOLERANCE_POLICIES, allEntries = true)
    public TolerancePolicyResponse updateAndReturnDto(UUID policyId, TolerancePolicyRequest request) {
        return TolerancePolicyResponse.from(updateInternal(policyId, request));
    }

    @Transactional
    @Audited(action = "VOID", entityType = "POLICY", entityId = "#policyId")
    @CacheEvict(value = PolicyCacheConfig.TOLERANCE_POLICIES, allEntries = true)
    public TolerancePolicyResponse voidPolicy(UUID policyId) {
        TolerancePolicy policy = policyRepository.findById(policyId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy chính sách dung sai: " + policyId
                ));

        Long currentVersion = policy.getVersion() != null ? policy.getVersion().longValue() : null;
        IfMatchContext.verifyVersion(currentVersion);

        if (!policy.isActive()) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Chính sách dung sai đã ở trạng thái vô hiệu hóa"
            );
        }

        AuditContextHolder.setManualBeforeSnapshot(
                snapshotMapper.toSnapshotMap(TolerancePolicyResponse.from(policy))
        );

        policy.deactivate();
        TolerancePolicy saved = policyRepository.saveAndFlush(policy);
        return TolerancePolicyResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public CursorResponse<TolerancePolicyResponse> list(
            UUID supplierId,
            Boolean active,
            Integer limit,
            String cursor
    ) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        Specification<TolerancePolicy> spec = (root, query, cb) -> cb.conjunction();

        if (supplierId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("supplier").get("id"), supplierId));
        }

        if (active != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("active"), active));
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

        List<TolerancePolicy> rows = policyRepository.findBy(
                spec,
                q -> q.sortBy(ORDER).limit(normalizedLimit + 1).all()
        );

        List<TolerancePolicyResponse> dtoRows = rows.stream()
                .map(TolerancePolicyResponse::from)
                .toList();

        return CursorResponse.of(
                dtoRows,
                normalizedLimit,
                item -> CursorCodec.encodeCompositeCursor(item.createdAt(), item.id())
        );
    }

    private TolerancePolicy createInternal(TolerancePolicyRequest request) {
        Supplier supplier = resolveSupplier(request.supplierId());

        BigDecimal minAmount = parseDecimalOrNull(request.minAmount());
        BigDecimal maxAmount = parseDecimalOrNull(request.maxAmount());
        BigDecimal qtyPct = parseRequiredDecimal(request.qtyTolerancePct(), "qty_tolerance_pct");
        BigDecimal pricePct = parseRequiredDecimal(request.priceTolerancePct(), "price_tolerance_pct");
        BigDecimal amountAbs = parseDecimalOrDefault(request.amountToleranceAbs(), BigDecimal.ZERO);

        validatePercentage(qtyPct, "qty_tolerance_pct");
        validatePercentage(pricePct, "price_tolerance_pct");

        boolean requireGrn = request.requireGrn() == null || request.requireGrn();
        boolean isDefault = Boolean.TRUE.equals(request.isDefault());
        boolean isActive = request.active() == null || request.active();

        if (isActive && isDefault) {
            boolean activeDefaultExists = policyRepository.findByActiveTrue().stream()
                    .anyMatch(TolerancePolicy::isDefault);
            if (activeDefaultExists) {
                throw new BusinessException(
                        ErrorCode.DUPLICATE_RESOURCE,
                        "Đã tồn tại chính sách dung sai mặc định đang hoạt động"
                );
            }
        }

        TolerancePolicy policy = new TolerancePolicy(
                request.name(),
                supplier,
                request.itemCategory(),
                minAmount,
                maxAmount,
                qtyPct,
                pricePct,
                amountAbs,
                requireGrn,
                isDefault
        );

        if (!isActive) {
            policy.deactivate();
        }

        try {
            return policyRepository.saveAndFlush(policy);
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessException(
                    ErrorCode.DUPLICATE_RESOURCE,
                    "Đã tồn tại chính sách dung sai mặc định đang hoạt động"
            );
        }
    }

    private TolerancePolicy updateInternal(UUID policyId, TolerancePolicyRequest request) {
        TolerancePolicy policy = policyRepository.findById(policyId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.NOT_FOUND,
                        "Không tìm thấy chính sách dung sai: " + policyId
                ));

        Long currentVersion = policy.getVersion() != null ? policy.getVersion().longValue() : null;
        IfMatchContext.verifyVersion(currentVersion);

        AuditContextHolder.setManualBeforeSnapshot(
                snapshotMapper.toSnapshotMap(TolerancePolicyResponse.from(policy))
        );

        Supplier supplier = resolveSupplier(request.supplierId());

        BigDecimal minAmount = parseDecimalOrNull(request.minAmount());
        BigDecimal maxAmount = parseDecimalOrNull(request.maxAmount());
        BigDecimal qtyPct = parseRequiredDecimal(request.qtyTolerancePct(), "qty_tolerance_pct");
        BigDecimal pricePct = parseRequiredDecimal(request.priceTolerancePct(), "price_tolerance_pct");
        BigDecimal amountAbs = parseDecimalOrDefault(request.amountToleranceAbs(), BigDecimal.ZERO);

        validatePercentage(qtyPct, "qty_tolerance_pct");
        validatePercentage(pricePct, "price_tolerance_pct");

        boolean requireGrn = request.requireGrn() != null ? request.requireGrn() : policy.isRequireGrn();
        boolean isDefault = request.isDefault() != null ? request.isDefault() : policy.isDefault();
        boolean isActive = request.active() != null ? request.active() : policy.isActive();
        if (isActive && isDefault) {
            boolean anotherActiveDefaultExists = policyRepository.findByActiveTrue().stream()
                    .anyMatch(p -> p.isDefault() && !p.getId().equals(policy.getId()));
            if (anotherActiveDefaultExists) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR,
                        "Đã tồn tại chính sách dung sai mặc định đang hoạt động"
                );
            }
        }
        policy.update(
                request.name(),
                supplier,
                request.itemCategory(),
                minAmount,
                maxAmount,
                qtyPct,
                pricePct,
                amountAbs,
                requireGrn,
                isDefault
        );

        if (isActive) {
            policy.activate();
        } else {
            policy.deactivate();
        }

        return policyRepository.saveAndFlush(policy);
    }

    private Supplier resolveSupplier(UUID supplierId) {
        if (supplierId == null) {
            return null;
        }
        return supplierRepository.findById(supplierId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy nhà cung cấp: " + supplierId
                ));
    }

    private BigDecimal parseRequiredDecimal(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Trường " + fieldName + " không được để trống");
        }
        return new BigDecimal(raw.trim()).setScale(4, RoundingMode.HALF_UP);
    }

    private BigDecimal parseDecimalOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return new BigDecimal(raw.trim()).setScale(4, RoundingMode.HALF_UP);
    }

    private BigDecimal parseDecimalOrDefault(String raw, BigDecimal defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue.setScale(4, RoundingMode.HALF_UP);
        }
        return new BigDecimal(raw.trim()).setScale(4, RoundingMode.HALF_UP);
    }

    private void validatePercentage(BigDecimal value, String fieldName) {
        if (value.compareTo(BigDecimal.ZERO) < 0 || value.compareTo(MAX_PERCENTAGE) > 0) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Trường " + fieldName + " phải nằm trong khoảng từ 0 đến 100"
            );
        }
    }
}