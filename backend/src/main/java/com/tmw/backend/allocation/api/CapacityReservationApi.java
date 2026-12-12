package com.tmw.backend.allocation.api;

import java.util.List;

/**
 * Giữ chỗ hạn mức KHÔNG ném lỗi khi vượt hạn mức (giai đoạn 3, mục BE-3: "khi vượt hạn mức, hàm trả kết quả
 * có cấu trúc kèm Capacity hiện tại, để BE-5 và BE-6 xử lý từng dòng mà không làm hỏng transaction").
 *
 * <p>Vì sao cần tách khỏi {@link CapacityAllocationService#reserveBatch}: hàm đó ném
 * {@link AllocationCapacityExceededException}; exception đi qua một phương thức {@code @Transactional}
 * đánh dấu cả transaction đang chạy là rollback-only, nên match-runs không thể "ghi ngoại lệ cho dòng đó
 * rồi xử lý tiếp các dòng còn lại".</p>
 *
 * <p>Chủ sở hữu: BE-3. Bản cài đặt đầu tiên do BE-5 viết để không bị chặn; BE-3 review.</p>
 */
public interface CapacityReservationApi {

    /**
     * Khóa các dòng po_line_capacity theo po_line_id tăng dần (SELECT ... FOR UPDATE), rồi với từng yêu cầu
     * theo đúng thứ tự đã sắp: nếu còn đủ hạn mức (vế PO, và vế GRN khi requireGrn) thì giữ chỗ, ngược lại
     * bỏ qua và trả {@link ReservationOutcome#reserved()} = false kèm snapshot hiện tại.
     * Kết quả trả về theo đúng thứ tự của {@code items}.
     */
    List<ReservationOutcome> tryReserveBatch(List<AllocationLineRequest> items);

    /**
     * @param request  yêu cầu gốc
     * @param reserved true nếu đã giữ chỗ
     * @param capacity snapshot sau khi xử lý (đã cộng phần giữ chỗ nếu reserved = true)
     * @param reason   null nếu reserved; ngược lại "PO_CAPACITY" hoặc "GRN_CAPACITY"
     */
    record ReservationOutcome(
            AllocationLineRequest request,
            boolean reserved,
            CapacitySnapshot capacity,
            String reason
    ) {
        public static final String PO_CAPACITY = "PO_CAPACITY";
        public static final String GRN_CAPACITY = "GRN_CAPACITY";
    }
}
