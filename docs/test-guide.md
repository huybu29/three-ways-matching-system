# Hướng dẫn kiểm thử toàn bộ dự án

Làm lần lượt từ phần 1 đến phần 6. Phần 2 là kiểm thử tự động, phần 3 và 4 là bấm tay trên giao diện, phần 5 kiểm cơ sở dữ liệu và vận hành. Các con số ở cột "Kết quả mong đợi" lấy từ một lượt bấm thật trên trình duyệt với cơ sở dữ liệu mới, nên chỉ đúng khi bạn cũng bắt đầu từ cơ sở dữ liệu mới và nhập đúng dữ liệu trong bảng.

Lệnh viết cho **PowerShell**, chạy tại thư mục gốc của dự án. Nếu `.env` đổi tên người dùng PostgreSQL thì thay `twm_admin` cho đúng.

## 1. Chuẩn bị

Cần có: Docker Desktop đang chạy, JDK 21, Maven, Node.js 20 trở lên, k6 (cho mục 2.4).

Kiểm thử trên cơ sở dữ liệu riêng để không đụng dữ liệu đang có:

```powershell
docker compose up -d postgres
docker compose exec postgres createdb -U twm_admin tmw_auto
docker compose exec postgres createdb -U twm_admin tmw_kiemthu
```

`tmw_auto` dùng cho phần 2, `tmw_kiemthu` dùng cho phần 3 đến 5. Muốn làm lại từ đầu thì tạo một cơ sở dữ liệu tên khác.

## 2. Kiểm thử tự động

### 2.1 Backend

```powershell
cd backend
mvn test
cd ..
```

**Mong đợi:** `BUILD SUCCESS`, 487 test, `Failures: 0, Errors: 0`. Phần này gồm kiểm thử đơn vị, tích hợp trên PostgreSQL thật, 50 luồng đồng thời, ranh giới module (ArchUnit) và đối chiếu API với `docs/openapi.yaml`.

### 2.2 Frontend

```powershell
cd frontend
npm ci
npm run lint
npm run build
cd ..
```

**Mong đợi:** `lint` 0 lỗi (có 1 cảnh báo ở `axiosClient.ts`), `build` hoàn tất. Phông chữ nằm sẵn trong dự án nên `build` không cần Internet.

### 2.3 API đầu cuối (Newman)

Khởi động bằng profile `local` trên `tmw_auto`:

```powershell
$env:POSTGRES_DB="tmw_auto"; $env:SPRING_PROFILES_ACTIVE="local"; $env:APP_SEED_BATCH4_ENABLED="false"
docker compose up --build -d
docker compose ps
```

Phải đặt `APP_SEED_BATCH4_ENABLED=false`, nếu không backend dừng vì profile `local` chưa có nhà cung cấp nào. Khi cả ba dịch vụ `healthy`, chạy đúng thứ tự:

```powershell
npx newman run qa/postman/01-auth-and-masterdata.postman_collection.json -e qa/postman/ci.postman_environment.json --export-environment reports/env.json
npx newman run qa/postman/02-documents.postman_collection.json -e reports/env.json --export-environment reports/env.json
npx newman run qa/postman/03-matching.postman_collection.json -e reports/env.json --export-environment reports/env.json
npx newman run qa/postman/04-approval-posting-exceptions.postman_collection.json -e reports/env.json
```

**Mong đợi:** lần lượt 15, 12, 17 và 50 phép kiểm tra, cột `failed` đều là 0.

### 2.4 Tải đồng thời (k6)

Giữ nguyên hệ thống ở mục 2.3 rồi chạy:

```powershell
k6 run perf/k6/phase5-stress.js
```

**Mong đợi:** mọi ngưỡng có dấu ✓, trong đó `manual_capacity_201` = 10, `manual_capacity_409` = 40, `deadlock_errors` = 0, `server_5xx_errors` = 0; hai dòng `[reconciliation]` ghi `reserved=100 remaining=0`. Chép p95 vào `docs/performance-results.md`.

## 3. Kiểm thử trên giao diện

Chuyển sang profile `demo` trên cơ sở dữ liệu trống `tmw_kiemthu`:

```powershell
$env:POSTGRES_DB="tmw_kiemthu"; $env:SPRING_PROFILES_ACTIVE="demo"; $env:APP_SEED_BATCH4_ENABLED="true"
docker compose up -d
docker compose ps
```

Mở http://localhost:3000. Mật khẩu của mọi tài khoản là `Password@123`. Nên dùng nhiều cửa sổ (thường, ẩn danh, trình duyệt khác) để đăng nhập nhiều vai trò cùng lúc.

Ghi kết quả vào cột cuối: Đ (đạt) hoặc S (sai, kèm số lỗi ở phần 6).

### 3.1 Đăng nhập và phân quyền

| Mã | Tài khoản | Thao tác | Kết quả mong đợi | Đ/S |
| --- | --- | --- | --- | --- |
| A1 | `admin`, mật khẩu `sai` | Đăng nhập | "Tên đăng nhập hoặc mật khẩu không đúng" | |
| A2 | `admin` | Đăng nhập | Vào trang Việc cần làm; menu đủ 11 mục; không có nút Đối chiếu tự động, Duyệt, Ghi sổ | |
| A3 | `matcher` | Xem menu, rồi mở thẳng http://localhost:3000/audit-logs | Menu không có Duyệt và ghi sổ, Thuế GTGT đầu vào, Nhật ký kiểm toán; trang mở thẳng báo "Tài khoản này không mở được trang" | |
| A4 | `approver` | Xem menu | Có Đơn đặt hàng, Hóa đơn, Đối chiếu, Ngoại lệ, Duyệt và ghi sổ; không có Phiếu nhập kho, Thuế, Nhật ký | |
| A5 | `poster` | Xem menu | Có Đối chiếu, Duyệt và ghi sổ, Thuế GTGT đầu vào; không có Hóa đơn, Ngoại lệ | |
| A6 | `auditor` | Xem menu, mở Ngoại lệ | Có Thuế GTGT đầu vào, Nhật ký kiểm toán; trang Ngoại lệ không có nút Xử lý | |
| A7 | Bất kỳ | Đăng xuất, mở lại http://localhost:3000/invoices | Bị đưa về trang đăng nhập | |

Mọi vai trò xem được Nhà cung cấp và Chính sách dung sai, nhưng chỉ `admin` có nút thêm và sửa.

### 3.2 Danh mục (tài khoản `admin`)

| Mã | Thao tác | Kết quả mong đợi | Đ/S |
| --- | --- | --- | --- |
| B1 | Thêm nhà cung cấp: mã `SUP-KT-01`, tên `Công ty TNHH Kiểm Thử`, MST `0312345678` | Báo "Đã thêm nhà cung cấp SUP-KT-01", hiện trong bảng | |
| B2 | Thêm nhà cung cấp mã `SUP-KT-02`, cùng MST `0312345678` | "Dữ liệu bị trùng", mã lỗi `DUPLICATE_RESOURCE` | |
| B3 | Thêm nhà cung cấp mã `SUP-KT-02`, MST `12345` | Không lưu được, báo mã số thuế không hợp lệ | |
| B4 | Mở **hai cửa sổ** cùng `admin`, cả hai bấm Sửa `SUP-KT-01`. Cửa sổ 1 sửa địa chỉ, lưu. Cửa sổ 2 sửa tên, lưu | Cửa sổ 1 lưu được. Cửa sổ 2 báo "Dữ liệu vừa được người khác sửa"; bấm Tải lại bản mới nhất thì thấy địa chỉ vừa sửa | |
| B5 | Thêm chính sách: tên `KT 2%`, nhà cung cấp `SUP-KT-01`, số lượng `2`, đơn giá `1.5`, thành tiền `10000`, bắt buộc có phiếu nhập kho | Lưu được | |
| B6 | Thêm chính sách khác với số lượng `101` | Không lưu được | |
| B7 | Thêm chính sách và đánh dấu "Mọi hóa đơn chưa có chính sách riêng (chính sách mặc định)" | Báo đã tồn tại chính sách mặc định | |
| B8 | Thêm chính sách `KT tắt` cho `SUP-KT-01`, số lượng `1`; bấm Sửa, bỏ dấu "Đang áp dụng", lưu | Biến khỏi danh sách | |
| B9 | Chọn trạng thái "Đã tắt" | Chỉ thấy `KT tắt` | |

### 3.3 Luồng chính: từ đơn đặt hàng đến ghi sổ

Dùng ngày trong tháng 12/2026 cho mọi chứng từ. Xem số đã dùng của một đơn: mở **Đơn đặt hàng**, bấm vào số đơn.

| Mã | Tài khoản | Thao tác | Kết quả mong đợi | Đ/S |
| --- | --- | --- | --- | --- |
| C1 | `matcher` | Tạo đơn đặt hàng `PO-KT-01` cho `SUP-KT-01`: mã hàng `KT-GIAY`, số lượng 100, đơn giá 50000, thuế suất 10% | Đơn "Đang mở", tiền hàng 5.000.000; còn lại 100 | |
| C2 | `matcher` | Tạo lại đơn cùng số `PO-KT-01` | Báo số đơn đặt hàng đã tồn tại | |
| C3 | `matcher` | Tạo phiếu nhập kho `GRN-KT-01A` cho đơn này, nhận 60 | Đã nhập kho 60 | |
| C4 | `matcher` | Nhập hóa đơn: chọn đơn `PO-KT-01`, ký hiệu `1C26TKT`, số `0000001`, ngày 15/12/2026, sửa số lượng thành 40 | Tiền hàng 2.000.000, thuế 200.000, tổng 2.200.000; trạng thái "Chưa đối chiếu" | |
| C5 | `matcher` | Nhập lại hóa đơn cùng ký hiệu và số | "Hóa đơn này đã được nhập trước đó"; trang Ngoại lệ có thêm một dòng "Hóa đơn trùng" | |
| C6 | `matcher` | Ngoại lệ, bấm Xử lý ở dòng "Hóa đơn trùng" của `1C26TKT-0000001`, giữ lựa chọn Bỏ qua, nhập lý do | Dòng đó biến khỏi danh sách | |
| C7 | `matcher` | Đối chiếu, chọn `1C26TKT-0000001`, bấm Đối chiếu tự động | "Hóa đơn khớp"; bảng ba màu hiện `PO-KT-01`, `GRN-KT-01A`, kết quả Khớp; đơn đang giữ 40, còn lại 60 | |
| C8 | `poster` | Duyệt và ghi sổ, xem mục "Chờ ghi sổ" | Chưa có `1C26TKT-0000001` vì chưa duyệt | |
| C9 | `approver` | Duyệt và ghi sổ, chọn hóa đơn, bấm Duyệt | "Đã duyệt hóa đơn 1C26TKT-0000001, chuyển sang chờ ghi sổ" | |
| C10 | `poster` | Chọn hóa đơn, bấm Ghi sổ, xác nhận | Hóa đơn "Đã ghi sổ"; đơn "Ghi sổ một phần", đã ghi sổ 40, đang giữ 0 | |
| C11 | `approver` | Trang Hóa đơn, tìm nút Hủy ở hóa đơn `0000001` | Không có nút vì đã ghi sổ | |
| C12 | `matcher` | Hàng về đợt hai: tạo phiếu `GRN-KT-01B` cho `PO-KT-01` | Ô số lượng điền sẵn 40; lưu xong đã nhập kho 100 | |

### 3.4 Từ chối, hủy và trả lại số lượng

| Mã | Tài khoản | Thao tác | Kết quả mong đợi | Đ/S |
| --- | --- | --- | --- | --- |
| D1 | `matcher` | Nhập hóa đơn `0000002` cho `PO-KT-01`, số lượng 60; đối chiếu tự động | "Chờ duyệt"; đơn đang giữ 60, còn lại 0 | |
| D2 | `approver` | Bấm Từ chối khi ô ghi chú trống | Yêu cầu nhập lý do | |
| D3 | `approver` | Từ chối, lý do `Sai số lượng` | Hóa đơn "Bị từ chối"; đơn còn lại 60; trang Việc cần làm của `matcher` đếm 1 hóa đơn bị từ chối và trang Đối chiếu hiện lý do | |
| D4 | `matcher` | Nhập hóa đơn `0000003` giống D1; đối chiếu tự động; bấm Hủy đối chiếu, nhập lý do | Hóa đơn về "Chưa đối chiếu", có mục "Các lần đối chiếu trước"; đơn còn lại 60 | |
| D5 | `matcher`, `approver`, `poster` | Đối chiếu lại `0000003`, duyệt, ghi sổ | Hóa đơn "Đã ghi sổ"; đơn "Ghi sổ đủ", đã ghi sổ 100, còn lại 0 | |

### 3.5 Ghép tay và vượt số lượng

| Mã | Tài khoản | Thao tác | Kết quả mong đợi | Đ/S |
| --- | --- | --- | --- | --- |
| E1 | `matcher` | Tạo `PO-KT-02` và `PO-KT-03`, mỗi đơn: `KT-MU`, số lượng 10, đơn giá 120000, thuế suất 10%; tạo phiếu nhập kho đủ 10 cho từng đơn | Hai đơn "Đang mở", đã nhập kho 10 | |
| E2 | `matcher` | Nhập hóa đơn `0000004`, để "Hóa đơn không ghi số đơn", nhà cung cấp `SUP-KT-01`: `KT-MU`, số lượng 20, đơn giá 120000, thuế suất 10% | Tổng 2.640.000; sinh ngoại lệ "Không có đơn đặt hàng" | |
| E3 | `matcher` | Đối chiếu, chọn `0000004`, bấm Ghép tay. Dòng 1: `PO-KT-02`, số lượng 10. Thêm dòng ghép. Dòng 2: `PO-KT-03`, số lượng 10. Bấm Ghép | Phiếu nhập kho được chọn sẵn; hóa đơn "Chờ duyệt", bảng có hai dòng; ngoại lệ tự đóng | |
| E4 | `approver`, `poster` | Duyệt rồi ghi sổ | Hóa đơn "Đã ghi sổ" | |
| E5 | `matcher` | Tạo `PO-KT-04`: `KT-KINH`, số lượng 10, đơn giá 80000, thuế suất 10%; nhập kho đủ 10. Nhập hóa đơn `0000005` cho đơn này, số lượng 15. Ghép tay 15 vào đơn | Ô số lượng báo "Đơn chỉ còn 10"; bấm Ghép thì hiện "Đơn đặt hàng không còn đủ số lượng"; đơn vẫn còn lại 10 | |
| E6 | `approver` | Trang Hóa đơn, hủy `0000005` kèm lý do | Hóa đơn "Đã hủy" | |
| E7 | `matcher` | Nhập hóa đơn `0000007` không ghi số đơn, `SUP-KT-01`: `KT-GIAM`, số lượng 10, đơn giá 100000, thuế suất **8%** | Thuế 80.000, tổng 1.080.000; sinh ngoại lệ "Không có đơn đặt hàng". Để nguyên hóa đơn này | |

### 3.6 Phân tách nhiệm vụ

| Mã | Tài khoản | Thao tác | Kết quả mong đợi | Đ/S |
| --- | --- | --- | --- | --- |
| F1 | `matcher` | Nhập hóa đơn `0000006` cho `PO-KT-04`, số lượng 10 | "Chưa đối chiếu" | |
| F2 | `matcher_approver` | Đối chiếu tự động `0000006`, rồi mở Duyệt và ghi sổ | Không có nút Duyệt; ghi rõ bạn là người tạo đối chiếu nên không được tự duyệt | |
| F3 | `approver` | Duyệt, rồi xem mục "Chờ ghi sổ" | Duyệt được; không có nút Ghi sổ, ghi "Chờ người có vai trò Ghi sổ" | |
| F4 | `poster` | Ghi sổ | Hóa đơn "Đã ghi sổ" | |

Giao diện chặn trước khi gửi nên không thấy mã lỗi. Mã `403 SOD_VIOLATION`, duyệt hoặc ghi sổ hai lần và nhảy cóc trạng thái đã được kiểm tự động ở mục 2.1 (`SoDFraudIntegrationTest`) và một phần ở bộ Newman 04.

### 3.7 Bàn phím và màn hình nhỏ

| Mã | Thao tác | Kết quả mong đợi | Đ/S |
| --- | --- | --- | --- |
| K1 | Tải lại trang, bấm Tab một lần | Hiện nút "Bỏ qua menu" | |
| K2 | Dùng Tab và Enter mở một hộp thoại, rồi bấm Esc | Hộp thoại đóng, tiêu điểm về đúng nút đã mở | |
| K3 | Thu cửa sổ còn khoảng 390 px (F12, chế độ thiết bị), mở Đối chiếu, chọn một hóa đơn | Menu gập lại; trang tự cuộn tới chi tiết; chỉ bảng cuộn ngang, cả trang thì không | |

## 4. Ngoại lệ, kiểm toán và báo cáo

### 4.1 Tám loại ngoại lệ

Làm theo [demo-exceptions.md](demo-exceptions.md), đúng thứ tự trong bảng, xử lý và ghi sổ hết tám hóa đơn. `00000106` phải làm **sau cùng**, theo cách `admin` sửa mã số thuế thành `0398765430`.

**Mong đợi:** cả tám hóa đơn "Đã ghi sổ"; `00000107` về "Chưa đối chiếu" vì đã nhường số lượng. Trang Ngoại lệ chỉ còn ba dòng chưa xử lý: hóa đơn `0000007` ở bước E7, một "Lệch đơn giá" và một "Chưa nhập kho" của bộ dữ liệu demo cũ.

### 4.2 Thuế GTGT đầu vào (tài khoản `auditor`)

Đọc số ở phần Tổng quan đầu trang; dòng "Cộng" cuối bảng phải khớp.

| Mã | Kỳ | Số hóa đơn | Tiền hàng | Tiền thuế | Đ/S |
| --- | --- | ---: | ---: | ---: | --- |
| G1 | Tháng 1, 2026 | 0 | 0 | 0 | |
| G2 | Tháng 11, 2026 | 1 | 8.000.000 | 800.000 | |
| G3 | Tháng 12, 2026 | 13 | 20.305.000 | 2.014.500 | |
| G4 | Quý 4, 2026 | 14 | 28.305.000 | 2.814.500 | |

Ở G3, bảng theo thuế suất có hai dòng: 8% gồm 1 hóa đơn (`1C26TNL-00000105`), tiền hàng 800.000, thuế 64.000; 10% gồm 12 hóa đơn, tiền hàng 19.505.000, thuế 1.950.500. Bộ demo có một hóa đơn 1.000.000 lấy ngày khởi động lần đầu làm ngày hóa đơn; nếu khởi động sau tháng 12/2026 thì G3 và G4 cùng giảm 1 hóa đơn, 1.000.000 và 100.000.

### 4.3 Nhật ký kiểm toán (tài khoản `auditor`)

| Mã | Thao tác | Kết quả mong đợi | Đ/S |
| --- | --- | --- | --- |
| H1 | Lọc loại Đối chiếu, bấm Xem thêm nhật ký nếu cần | Có đủ Duyệt, Ghi sổ, Từ chối, Hủy | |
| H2 | Bấm Xem thay đổi ở một dòng Ghi sổ | Trạng thái: trước "Chờ ghi sổ", sau "Đã ghi sổ" | |
| H3 | Trong hộp thoại đó, bấm Lịch sử chứng từ này | Ô Mã chứng từ được điền sẵn; chỉ còn các dòng của một đối chiếu, do ba tên đăng nhập khác nhau tạo, duyệt và ghi sổ | |
| H4 | Lọc loại Chính sách dung sai | Có các dòng tạo và sửa chính sách ở mục 3.2 | |
| H5 | Lọc theo khoảng thời gian không có thao tác nào | "Không có thay đổi nào khớp bộ lọc" | |
| H6 | Bấm Bỏ lọc, nhập `approver` vào ô Người thực hiện (ô này cũng nhận mã người dùng) | Mọi dòng đều do `approver` thực hiện | |
| H7 | Nhập `abc` vào ô Mã chứng từ | Báo mã gồm 36 ký tự | |

## 5. Cơ sở dữ liệu và vận hành

### 5.1 Dữ liệu bất biến và hạn mức

```powershell
docker compose exec postgres psql -U twm_admin -d tmw_kiemthu
```

Dán từng lệnh. Cả bảy lệnh **phải bị từ chối**:

```sql
UPDATE audit_logs SET action = 'X';
DELETE FROM audit_logs;
TRUNCATE audit_logs;
UPDATE match SET summary_reason = 'x' WHERE status = 'POSTED';
DELETE FROM match_line WHERE match_id IN (SELECT id FROM match WHERE status = 'POSTED');
UPDATE journal_entry SET total_amount = 1;
DELETE FROM journal_entry;
```

**Mong đợi:** ba lệnh đầu báo `audit_logs is append-only`, bốn lệnh sau báo `immutable`. Sau đó chạy câu kiểm tra 2 và 3 ở [runbook, mục 5.1](runbook.md#51-phục-hồi-vào-cơ-sở-dữ-liệu-mới-và-kiểm-tra): cả hai phải ra 0 dòng. Gõ `\q` để thoát.

### 5.2 Vận hành

| Mã | Thao tác | Kết quả mong đợi | Đ/S |
| --- | --- | --- | --- |
| I1 | Mở http://localhost:8080/actuator/health | `"status":"UP"` | |
| I2 | `docker compose logs backend --tail 5` | Log dạng JSON | |
| I3 | Sao lưu `tmw_kiemthu` rồi phục hồi theo runbook mục 4 và 5.1, nhớ đổi tên cơ sở dữ liệu trong lệnh | Số dòng các bảng khớp bản gốc; ghi vào nhật ký diễn tập, mục 5.4 của runbook | |
| I4 | `docker compose restart backend`, đợi `healthy`, đăng nhập lại | Dữ liệu còn nguyên, dữ liệu demo không bị tạo thêm | |

### 5.3 Trở về môi trường cũ

```powershell
Remove-Item Env:POSTGRES_DB, Env:SPRING_PROFILES_ACTIVE, Env:APP_SEED_BATCH4_ENABLED
docker compose up -d
```

## 6. Tổng kết

### Đối chiếu với tiêu chí nghiệm thu

| Tiêu chí (mục 7 của mô tả dự án) | Kiểm ở |
| --- | --- |
| Trọn luồng trên giao diện với ba tài khoản | 3.3 |
| Hạn mức khi 50 yêu cầu đồng thời | 2.1, 2.4, E5 |
| Phân tách nhiệm vụ | 2.1, 2.3, 3.6 |
| Hoàn tác khi ghi sổ lỗi | 2.1 (`postingFailure_rollsBackEverything`) |
| Audit đủ và không sửa được | 4.3, 5.1 |
| Idempotency và phiên bản | 2.3 (bộ 01, 02, 03), B4 |
| Tám loại ngoại lệ | 4.1 |
| Báo cáo thuế, gồm kỳ trống và nhiều thuế suất | 4.2 |
| CI xanh, tài liệu, chạy bằng một lệnh | Pull request trên GitHub; mục 3 |

### Mẫu ghi lỗi

| Số | Mã bước | Tài khoản | Đã làm gì | Mong đợi | Thực tế | Mã lỗi và `trace_id` |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | | | | | | |

`trace_id` là "mã tra cứu" ở cuối mỗi khung báo lỗi trên giao diện. Tìm log tương ứng bằng `docker compose logs backend | Select-String <trace_id>`.
