# Quyết định cơ chế khóa & thứ tự khóa — BE-3 (PO & Capacity Engine)

**Trạng thái:** Đã chốt (sau spike 50 luồng giai đoạn 1) · **Phạm vi:** `allocation`, `matching`, `approval`, `posting`

## 1. Bất biến cần bảo vệ
Trên mọi `po_line_id`, ở mọi thời điểm sau commit:
1. `allocated_qty >= 0`, `reserved_qty >= 0`, `allocated_qty + reserved_qty <= ordered_qty`.
2. `allocated_amount >= 0`, `reserved_amount >= 0`, `allocated_amount + reserved_amount <= ordered_amount`.
3. Khi `require_grn = true`: `allocated_qty + reserved_qty <= received_qty`.
4. `po_line_capacity.(reserved_*, allocated_*) == SUM(match_line WHERE allocation_state IN ('RESERVED', 'ALLOCATED'))`.

## 2. Quyết định cơ chế khóa: Khóa bi quan (`PESSIMISTIC_WRITE`) + `@Version`
So sánh từ spike giai đoạn 1 (`CapacityConcurrencySpikeTest` — điền số liệu thực đo từ log local vào bảng dưới):

| Cơ chế | Tải kiểm thử | Thành công / Từ chối | Vi phạm bất biến | Thời gian thực đo | Kết luận |
| :--- | :--- | :--- | :--- | :--- | :--- |
| Conditional `UPDATE` | 50 luồng / 1 dòng | 10 / 40 | 0 | `<điền ms>` | Nhanh cho 1 dòng đơn, nhưng khó trả `CapacitySnapshot` nhất quán + xử lý từng dòng trong batch nhiều dòng mà không đọc lại/retry. |
| `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE` / `FOR NO KEY UPDATE`) | 50 luồng / 1 dòng | 10 / 40 | 0 | `<điền ms>` | **Chọn.** Đọc + kiểm tra + cập nhật nhất quán trong 1 lần khóa, cho phép `reserveBatch` trả kết quả có cấu trúc kèm `CapacitySnapshot` hiện tại không cần rollback. |

* `@Version` được giữ lại làm lớp phòng thủ phụ (chặn ghi đè nếu có công cụ/migration cập nhật bỏ qua khóa bi quan).
* Lưu ý PostgreSQL: Hibernate ánh xạ `LockModeType.PESSIMISTIC_WRITE` thành `FOR NO KEY UPDATE` (hoặc `FOR UPDATE` ở native SQL), đều tuần tự hóa lẫn nhau và không chặn kiểm tra khóa ngoại `FOR KEY SHARE`.

## 3. Quy tắc thứ tự khóa toàn cục (Global Lock Order DAG)
Mọi transaction chạm nhiều thực thể **bắt buộc** lấy khóa theo đúng thứ tự một chiều: