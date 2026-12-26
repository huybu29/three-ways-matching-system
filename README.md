# Three-Way Matching System

Hệ thống đối chiếu ba chiều Đơn đặt hàng (PO) – Phiếu nhập kho (GRN) – Hóa đơn, có duyệt, ghi sổ, kiểm soát bất kiêm nhiệm và nhật ký kiểm toán.

## Chạy bằng một lệnh

Cần Docker có Docker Compose v2 (2.24 trở lên). Tại thư mục gốc:

```bash
docker compose up --build -d
```

Lần đầu mất vài phút để tải thư viện. Kiểm tra bằng `docker compose ps`: cả ba dịch vụ phải ở trạng thái `healthy`.

| Dịch vụ | Địa chỉ |
| --- | --- |
| Giao diện | http://localhost:3000 |
| API | http://localhost:8080/api |
| Kiểm tra tình trạng | http://localhost:8080/actuator/health |
| PostgreSQL | `localhost:5432`, cơ sở dữ liệu `three_way_matching` |

Muốn đổi cổng, mật khẩu hoặc profile thì chép `.env.example` thành `.env` rồi sửa. Không commit `.env`.

## Tài khoản dùng thử

Chỉ được tạo ở profile `demo`, `local`, `dev`, `test`. Mật khẩu chung: `Password@123`.

| Tài khoản | Vai trò | Việc chính |
| --- | --- | --- |
| `admin` | ADMIN | Nhà cung cấp, chính sách dung sai |
| `matcher` | MATCHER | Nhập PO, GRN, hóa đơn; đối chiếu; xử lý ngoại lệ |
| `approver` | APPROVER | Duyệt, từ chối đối chiếu; hủy hóa đơn; đóng PO |
| `poster` | POSTER | Ghi sổ |
| `auditor` | AUDITOR | Xem nhật ký kiểm toán, báo cáo thuế GTGT đầu vào |
| `matcher_approver` | MATCHER, APPROVER | Thử kiểm soát bất kiêm nhiệm |

Luồng thử nhanh: `matcher` nhập PO, GRN, hóa đơn rồi chạy đối chiếu; `approver` duyệt; `poster` ghi sổ. Người tạo, người duyệt và người ghi sổ phải là ba người khác nhau.

## Profile

| Profile | Dùng khi | Dữ liệu khởi tạo |
| --- | --- | --- |
| `demo` (mặc định của Compose) | Trình diễn | Tài khoản và chứng từ mẫu |
| `local` | Phát triển, chạy Newman và k6 | Chỉ tài khoản mẫu |
| `prod` | Vận hành thật | Không có; phải tự đặt bí mật và tạo quản trị viên đầu tiên theo [runbook](docs/runbook.md#3-khởi-tạo-môi-trường-thật) |

Khi chạy `local` hoặc `prod` bằng Docker Compose, đặt thêm `APP_SEED_BATCH4_ENABLED=false`; nếu không, backend dừng vì chưa có nhà cung cấp để tạo dữ liệu mẫu.

Không chuyển một cơ sở dữ liệu đã chạy `local` sang `demo`: dữ liệu mẫu có chính sách mặc định riêng nên ứng dụng sẽ không khởi động được.

## Phát triển và kiểm thử

Cần JDK 21, Maven 3.9, Node.js 20 và Docker đang chạy (Testcontainers dùng PostgreSQL thật).

```bash
# Backend
cd backend
mvn test                         # toàn bộ unit, integration, ArchUnit, hợp đồng OpenAPI
mvn spring-boot:run -Dspring-boot.run.profiles=local

# Frontend
cd frontend
npm ci
npm run dev
npm run lint && npm run build
npm run gen:api                  # sinh lại kiểu dữ liệu sau khi sửa docs/openapi.yaml
```

Kiểm thử đầu cuối, cần backend chạy profile `local` trên cơ sở dữ liệu trống. Chạy lần lượt bốn bộ trong `qa/postman`, theo đúng thứ tự như trong `.github/workflows/ci.yml`:

```bash
newman run qa/postman/01-auth-and-masterdata.postman_collection.json \
  -e qa/postman/ci.postman_environment.json --export-environment reports/env.json
newman run qa/postman/02-documents.postman_collection.json \
  -e reports/env.json --export-environment reports/env.json
```

Bộ 03 và 04 chạy tương tự bộ 02. Kiểm thử tải:

```bash
k6 run perf/k6/phase5-stress.js
```

## Khi sửa API

Sửa `docs/openapi.yaml` cùng lúc với mã nguồn. `OpenApiContractIntegrationTest` gọi mọi endpoint và báo lỗi nếu phản hồi thừa, thiếu hoặc sai kiểu so với đặc tả. Sau đó chạy `npm run gen:api` trong `frontend`.

## Cấu trúc

| Thư mục | Nội dung |
| --- | --- |
| `backend` | Spring Boot 4, modular monolith; ranh giới module được ArchUnit kiểm tra |
| `frontend` | Next.js 16, TypeScript |
| `docs` | Đặc tả API, runbook, kết quả tải, quyết định thiết kế |
| `qa/postman` | Bộ kiểm thử đầu cuối |
| `perf/k6` | Kịch bản tải |

## Tài liệu

- [Runbook vận hành, sao lưu và phục hồi](docs/runbook.md)
- [Hướng dẫn kiểm thử toàn bộ](docs/test-guide.md)
- [Kịch bản demo tám loại ngoại lệ](docs/demo-exceptions.md)
- [Đặc tả API](docs/openapi.yaml)
- [Kết quả kiểm thử tải](docs/performance-results.md)
- [Idempotency-Key và ETag](docs/idempotency-and-etag-guide.md)
- [Cơ chế khóa và thứ tự khóa](docs/design/be3-locking-and-order-decision.md)
