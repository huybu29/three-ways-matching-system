# Cấu hình đề xuất HikariCP & PostgreSQL Timeout cho tải 50 luồng đồng thời

## 1. Bối cảnh & Mục tiêu
Khi 50 yêu cầu đồng thời (concurrent requests) cùng thực hiện giữ chỗ hạn mức (`conditionalReserve`) hoặc đối chiếu trên cùng một `po_line_id`, cấu hình mặc định của HikariCP (`maximum-pool-size: 10`) khiến 40 luồng phải xếp hàng chờ kết nối và dễ kéo dài thời gian khóa hàng (row-level lock) trên PostgreSQL.

## 2. Cấu hình đề xuất (`backend/src/main/resources/application.yml`)

| Tham số | Giá trị đề xuất | Lý do kỹ thuật |
| :--- | :--- | :--- |
| `spring.datasource.hikari.maximum-pool-size` | `25` (`${DB_POOL_MAX_SIZE:25}`) | Đáp ứng 50 luồng đồng thời với độ trễ giao dịch ngắn (~5–30ms) mà không gây quá tải context-switch cho PostgreSQL. |
| `spring.datasource.hikari.minimum-idle` | `10` (`${DB_POOL_MIN_IDLE:10}`) | Giữ sẵn 10 kết nối ấm để tránh độ trễ khởi tạo TCP/SSL khi có spike đột ngột. |
| `spring.datasource.hikari.connection-timeout` | `5000` (5 giây) | Trả lỗi nhanh nếu toàn bộ pool bị bão hòa thay vì treo thread Tomcat vô hạn. |
| `spring.datasource.hikari.leak-detection-threshold` | `10000` (10 giây) | Cảnh báo sớm nếu có giao dịch giữ connection quá lâu chưa đóng. |
| `SET lock_timeout` | `'3000ms'` (3 giây) | Giao dịch chờ khóa hàng quá 3s sẽ ném `LockTimeoutException`, được `GlobalExceptionHandler` ánh xạ sang HTTP `503 Service Unavailable` kèm `Retry-After: 1`. |
| `SET statement_timeout` | `'10000ms'` (10 giây) | Ngắt các truy vấn chạy quá 10s để giải phóng kết nối về lại Hikari pool. |

## 3. Kết quả kiểm thử 50 luồng (`Hikari50ThreadsConcurrencyTest`)
- **Kịch bản:** 50 luồng đồng thời tranh chấp 1 PO line có hạn mức 100 đơn vị (mỗi luồng giữ 10 đơn vị).
- **Kết quả:** Đúng 10 luồng thành công (`200/201`), 40 luồng còn lại nhận `AllocationCapacityExceededException` (`409 Conflict`), không xảy ra âm hạn mức (over-allocation) hay lỗi `500` thô; metrics `tmw.allocation.capacity.conflict.total` và `tmw.allocation.reserve.duration` ghi nhận đủ 50 lượt.