package com.tmw.backend.masterdata.api;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Kết quả đánh giá dung sai.
 * priorityLevel: 1 = NCC + nhóm hàng, 2 = NCC, 3 = nhóm hàng hoặc khoảng tiền, 4 = mặc định.
 * Ba ngưỡng cuối là của chính sách đã áp dụng, dùng để ghi vào thông báo và chi tiết ngoại lệ.
 */
public record ToleranceEvaluation(
        UUID policyId,
        String policyName,
        int priorityLevel,
        boolean qtyWithinTolerance,
        boolean priceWithinTolerance,
        boolean amountWithinTolerance,
        boolean grnRequirementMet,
        boolean withinTolerance,
        BigDecimal qtyTolerancePct,
        BigDecimal priceTolerancePct,
        BigDecimal amountToleranceAbs
) {
    public ToleranceEvaluation(
            UUID policyId,
            String policyName,
            int priorityLevel,
            boolean qtyWithinTolerance,
            boolean priceWithinTolerance,
            boolean amountWithinTolerance,
            boolean grnRequirementMet,
            boolean withinTolerance
    ) {
        this(policyId, policyName, priorityLevel, qtyWithinTolerance, priceWithinTolerance, amountWithinTolerance,
                grnRequirementMet, withinTolerance, null, null, null);
    }
}
