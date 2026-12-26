# Frontend

Giao diện Next.js của hệ thống đối chiếu ba chiều. Cách chạy cả hệ thống xem ở [README gốc](../README.md).

```bash
npm ci
npm run dev      # http://localhost:3000, cần backend ở http://localhost:8080
npm run lint
npm run build
npm run gen:api  # sinh lại src/lib/api/schema.d.ts từ ../docs/openapi.yaml
```

| Biến môi trường | Ý nghĩa |
| --- | --- |
| `NEXT_PUBLIC_API_BASE_URL` | Địa chỉ backend, mặc định `http://localhost:8080` |
| `NEXT_PUBLIC_API_MOCKING` | `enabled` để dùng dữ liệu giả lập (MSW) khi không có backend |

Các phần dùng chung khi thêm hoặc sửa màn hình:

| Vị trí | Nội dung |
| --- | --- |
| `src/app/globals.css` | Màu, chữ và các lớp dùng chung (`btn`, `input`, `ledger`, `note`). Ba màu giấy `slip-po`, `slip-grn`, `slip-inv` chỉ dùng cho đơn đặt hàng, phiếu nhập kho và hóa đơn |
| `src/lib/labels.ts` | Tên tiếng Việt của trạng thái, ngoại lệ, cách xử lý, hành động kiểm toán |
| `src/components/ui` | Ô nhập, hộp thoại, trạng thái, khung bảng, thông báo |
| `src/app/fonts` | Phông Archivo (giấy phép OFL), không tải từ Internet khi build |

`src/lib/api/axiosClient.ts` tự gắn `Idempotency-Key` cho lệnh ghi và `If-Match` cho lệnh đổi trạng thái, dựa trên ETag của lần đọc gần nhất.
