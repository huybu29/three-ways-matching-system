package com.tmw.backend.masterdata.api;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Cổng công khai của masterdata để module matching (BE-5) đánh giá dung sai cho từng MatchLine.
 * Chính sách được chọn theo thứ tự: NCC + nhóm hàng, NCC, nhóm hàng hoặc khoảng tiền, mặc định.
 */
public interface ToleranceEvaluationApi {

    /**
     * @param supplierId       nhà cung cấp của hóa đơn
     * @param itemCategory     nhóm hàng của dòng (có thể null)
     * @param documentAmount   giá trị chứng từ dùng để chọn chính sách theo khoảng tiền
     * @param qtyVariancePct   % lệch số lượng
     * @param priceVariancePct % lệch đơn giá
     * @param amountVariance   chênh lệch thành tiền
     * @param grnPresent       đã có phiếu nhập kho hay chưa
     * @return kết quả; withinTolerance dùng để gắn within_tolerance cho MatchLine
     */
    ToleranceEvaluation evaluate(
            UUID supplierId,
            String itemCategory,
            BigDecimal documentAmount,
            BigDecimal qtyVariancePct,
            BigDecimal priceVariancePct,
            BigDecimal amountVariance,
            boolean grnPresent
    );
}
