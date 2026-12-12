package com.tmw.backend.matching.entity;

import java.math.BigDecimal;
import java.util.UUID;

import static com.tmw.backend.common.decimal.DecimalScales.MONEY_SCALE;
import static com.tmw.backend.common.decimal.DecimalScales.PCT_SCALE;
import static com.tmw.backend.common.decimal.DecimalScales.QTY_SCALE;
import static com.tmw.backend.common.decimal.DecimalScales.ROUNDING;
import com.tmw.backend.common.entity.BaseEntity;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.matching.api.AllocationState;
import com.tmw.backend.matching.api.MatchType;
import com.tmw.backend.matching.variance.VarianceResult;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Một dòng ghép: dòng hóa đơn ↔ dòng PO (↔ dòng GRN nếu 3 chiều).
 *
 * <p>Duy nhất theo (match, invoice_line, po_line, grn_line) – cho phép tách một dòng hóa đơn trên cùng
 * dòng PO thành nhiều dòng theo từng GRN (giao nhiều đợt, docs/design/be5-one-to-many-allocation-design.md 4.5).
 * Ràng buộc DB là unique index NULLS NOT DISTINCT {@code uk_match_line_inv_po_grn} trong migration
 * V202612121945; không khai báo ở @Table vì Hibernate không biểu diễn được NULLS NOT DISTINCT.</p>
 */
@Entity
@Table(
        name = "match_line",
        indexes = {
                @Index(name = "idx_match_line_po_line_alloc_state", columnList = "po_line_id, allocation_state"),
                @Index(name = "idx_match_line_grn_line_alloc_state", columnList = "grn_line_id, allocation_state")
        }
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MatchLine extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "match_id", nullable = false)
    private Match match;

    @Column(name = "line_no", nullable = false)
    private int lineNo;

    @Column(name = "invoice_line_id", nullable = false)
    private UUID invoiceLineId;

    @Column(name = "po_id", nullable = false)
    private UUID poId;

    @Column(name = "po_line_id", nullable = false)
    private UUID poLineId;

    @Column(name = "grn_line_id")
    private UUID grnLineId;

    @Enumerated(EnumType.STRING)
    @Column(name = "match_type", nullable = false, length = 16)
    private MatchType matchType;

    @Column(name = "matched_qty", nullable = false, precision = 19, scale = QTY_SCALE)
    private BigDecimal matchedQty;

    @Column(name = "invoice_unit_price", nullable = false, precision = 19, scale = MONEY_SCALE)
    private BigDecimal invoiceUnitPrice;

    @Column(name = "po_unit_price", nullable = false, precision = 19, scale = MONEY_SCALE)
    private BigDecimal poUnitPrice;

    @Column(name = "matched_amount", nullable = false, precision = 19, scale = MONEY_SCALE)
    private BigDecimal matchedAmount;

    @Column(name = "reference_qty", precision = 19, scale = QTY_SCALE)
    private BigDecimal referenceQty;

    @Column(name = "qty_variance", precision = 19, scale = QTY_SCALE)
    private BigDecimal qtyVariance;

    @Column(name = "qty_variance_pct", precision = 19, scale = PCT_SCALE)
    private BigDecimal qtyVariancePct;

    @Column(name = "price_variance", precision = 19, scale = MONEY_SCALE)
    private BigDecimal priceVariance;

    @Column(name = "price_variance_pct", precision = 19, scale = PCT_SCALE)
    private BigDecimal priceVariancePct;

    @Column(name = "amount_variance", precision = 19, scale = MONEY_SCALE)
    private BigDecimal amountVariance;

    @Column(name = "within_tolerance")
    private Boolean withinTolerance;

    @Column(name = "confidence_score", precision = 5, scale = 4)
    private BigDecimal confidenceScore;

    @Enumerated(EnumType.STRING)
    @Column(name = "allocation_state", nullable = false, length = 16)
    private AllocationState allocationState;

    public MatchLine(
            UUID invoiceLineId,
            UUID poId,
            UUID poLineId,
            UUID grnLineId,
            MatchType matchType,
            BigDecimal matchedQty,
            BigDecimal invoiceUnitPrice,
            BigDecimal poUnitPrice
    ) {
        if (invoiceLineId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "invoiceLineId không được để trống");
        }
        if (poId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "poId không được để trống");
        }
        if (poLineId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "poLineId không được để trống");
        }
        if (matchType == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "matchType không được để trống");
        }
        if (matchType == MatchType.THREE_WAY && grnLineId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Đối chiếu 3 chiều (THREE_WAY) bắt buộc có grnLineId");
        }
        if (matchedQty == null || matchedQty.signum() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Số lượng đối chiếu (matchedQty) phải lớn hơn 0");
        }
        if (invoiceUnitPrice == null || invoiceUnitPrice.signum() < 0 || poUnitPrice == null || poUnitPrice.signum() < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Đơn giá hóa đơn và đơn giá PO không được âm");
        }

        this.invoiceLineId = invoiceLineId;
        this.poId = poId;
        this.poLineId = poLineId;
        this.grnLineId = grnLineId;
        this.matchType = matchType;
        this.matchedQty = matchedQty.setScale(QTY_SCALE, ROUNDING);
        this.invoiceUnitPrice = invoiceUnitPrice.setScale(MONEY_SCALE, ROUNDING);
        this.poUnitPrice = poUnitPrice.setScale(MONEY_SCALE, ROUNDING);
        this.matchedAmount = this.matchedQty.multiply(this.invoiceUnitPrice).setScale(MONEY_SCALE, ROUNDING);
        // Dòng mới chưa giữ chỗ hạn mức; Match.markReserved() chuyển đồng loạt sang RESERVED.
        this.allocationState = AllocationState.NONE;
    }

    public void applyVariance(VarianceResult r, boolean withinTolerance) {
        if (r == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Kết quả tính chênh lệch (VarianceResult) không được null");
        }
        this.referenceQty = r.referenceQty();
        this.qtyVariance = r.qtyVariance();
        this.qtyVariancePct = r.qtyVariancePct();
        this.priceVariance = r.priceVariance();
        this.priceVariancePct = r.priceVariancePct();
        this.amountVariance = r.amountVariance();
        this.withinTolerance = withinTolerance;
    }

    public void assignConfidenceScore(BigDecimal score) {
        if (score != null) {
            this.confidenceScore = score.setScale(4, ROUNDING);
        }
    }

    void attachTo(Match match, int lineNo) {
        this.match = match;
        this.lineNo = lineNo;
    }

    void reserve() {
        transitionAllocation(AllocationState.NONE, AllocationState.RESERVED);
    }

    void release() {
        transitionAllocation(AllocationState.RESERVED, AllocationState.RELEASED);
    }

    void allocate() {
        transitionAllocation(AllocationState.RESERVED, AllocationState.ALLOCATED);
    }

    /** Cùng (dòng hóa đơn, dòng PO, dòng GRN) – khóa nghiệp vụ của một dòng ghép trong Match. */
    boolean sameAllocationKey(MatchLine other) {
        return invoiceLineId.equals(other.invoiceLineId)
                && poLineId.equals(other.poLineId)
                && java.util.Objects.equals(grnLineId, other.grnLineId);
    }

    private void transitionAllocation(AllocationState expected, AllocationState target) {
        if (allocationState != expected) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Dòng đối chiếu " + getId() + " chỉ chuyển sang " + target
                            + " khi đang ở " + expected + " (hiện tại: " + allocationState + ")"
            );
        }
        allocationState = target;
    }
}