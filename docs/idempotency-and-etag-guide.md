# Hướng dẫn tích hợp Idempotency-Key & Optimistic Locking (ETag / If-Match)

## 1. Cơ chế Idempotency-Key (Tự động ở tầng Filter)
- **Áp dụng:** Bắt buộc với mọi request `POST` (trừ `/auth/login`, `/v1/auth/login`) và tự động kích hoạt cho `PUT` / `PATCH` / `DELETE` nếu client gửi kèm header `Idempotency-Key`.
- **Các BE module không cần viết thêm code kiểm tra trùng request trong Service.**
- **Hành vi hệ thống:**
  1. Gửi mới `(key, actor)`: Chèn bản ghi `IN_PROGRESS` bằng `INSERT ... ON CONFLICT`. Sau khi xử lý xong (`status < 500`), lưu toàn bộ status + headers + body vào cột `response` (`JSONB`) trong 24 giờ.
  2. Gửi lại cùng `key` + cùng payload khi đã `COMPLETED`: Phát lại nguyên trạng HTTP status, headers (`ETag`, `Location`, `X-Trace-Id`) và response body kèm header `X-Idempotency-Replayed: true`.
  3. Gửi lại cùng `key` + **khác payload/URI**: Trả `409 Conflict` (`code: IDEMPOTENCY_KEY_REUSED`).
  4. Gửi lại cùng `key` khi request đầu đang `IN_PROGRESS`: Trả `409 Conflict` (`code: IDEMPOTENCY_IN_PROGRESS`) kèm header `Retry-After: 2`.

---

## 2. Cơ chế ETag & `@RequireIfMatch` (Dành cho BE-2, BE-3, BE-4, BE-6)

### Bước 1: Trả về `version` trong Response DTO
`ETagResponseAdvice` tự động gắn header `ETag: "<version>"` vào HTTP Response nếu DTO trả về implements `VersionedResource` hoặc là Java `record` có trường `Long version` (hoặc hàm `getVersion()`):

```java
public record InvoiceResponse(
        UUID id,
        String invoiceNumber,
        String status,
        Long version // ETagResponseAdvice tự động xuất header: ETag: "0"
) implements VersionedResource {
    @Override
    public Long getVersion() {
        return version;
    }
}