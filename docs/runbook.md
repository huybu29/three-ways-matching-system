# Runbook vận hành

Mọi lệnh chạy tại thư mục gốc của dự án, dùng được trên cả PowerShell lẫn bash trừ khi ghi khác. Tên người dùng và cơ sở dữ liệu theo mặc định của `docker-compose.yml` (`twm_admin`, `three_way_matching`); nếu `.env` đặt khác thì thay cho đúng.

## 1. Khởi động, dừng, cập nhật

| Việc | Lệnh |
| --- | --- |
| Khởi động | `docker compose up --build -d` |
| Xem trạng thái | `docker compose ps` |
| Dừng, giữ dữ liệu | `docker compose down` |
| Khởi động lại backend | `docker compose restart backend` |
| Cập nhật phiên bản | Sao lưu (mục 4), lấy mã mới, rồi `docker compose up --build -d` |

`docker compose down -v` **xóa toàn bộ dữ liệu**. Không dùng trên môi trường có dữ liệu cần giữ.

Khi backend khởi động, Flyway tự chạy migration còn thiếu. Migration lỗi thì backend dừng và cơ sở dữ liệu giữ ở phiên bản trước migration bị lỗi.

## 2. Theo dõi

| Cần biết | Xem ở đâu |
| --- | --- |
| Còn sống không | `GET /actuator/health`, không cần đăng nhập |
| Số đo | `GET /actuator/metrics/{tên}`, cần token vai trò ADMIN hoặc AUDITOR |
| Log | `docker compose logs -f backend`, mỗi dòng là một JSON |

Số đo cần để ý:

| Tên | Ý nghĩa | Khi nào phải xem |
| --- | --- | --- |
| `tmw.allocation.reconciliation.last_drift_count` | Số dòng PO lệch hạn mức ở lần đối soát gần nhất, 15 phút một lần | Khác 0: làm ngay mục 6.1 |
| `tmw.allocation.capacity.conflict.total` | Số lần bị chặn vì vượt hạn mức | Tăng đột ngột |
| `http.server.requests` | Thời gian phản hồi | p95 vượt 1500 ms |
| `hikaricp.connections.pending` | Yêu cầu đang chờ kết nối | Lớn hơn 0 kéo dài |

**Tra một lỗi người dùng báo:** lấy `trace_id` trong thông báo lỗi hoặc header `X-Trace-Id`, rồi tìm trong log.

```bash
docker compose logs backend | grep <trace_id>                 # bash
docker compose logs backend | Select-String <trace_id>        # PowerShell
```

## 3. Khởi tạo môi trường thật

1. Tạo `.env` từ `.env.example`, đặt `SPRING_PROFILES_ACTIVE=prod`, `JWT_SECRET` (chuỗi ngẫu nhiên từ 32 ký tự), `POSTGRES_PASSWORD` và `APP_SEED_BATCH4_ENABLED=false`. Đừng bỏ sót: Compose có giá trị mặc định công khai cho hai bí mật này và mặc định bật dữ liệu mẫu.
2. `docker compose up --build -d`.
3. Profile `prod` không có tài khoản nào đăng nhập được. Tạo quản trị viên đầu tiên: mở `docker compose exec postgres psql -U twm_admin -d three_way_matching`, đổi tên và mật khẩu dưới đây rồi dán vào.

```sql
CREATE EXTENSION IF NOT EXISTS pgcrypto;
WITH u AS (
    INSERT INTO app_user (username, password_hash)
    VALUES ('ten_dang_nhap', crypt('mat_khau_manh', gen_salt('bf', 10)))
    RETURNING id
)
INSERT INTO user_role (user_id, role) SELECT id, 'ADMIN' FROM u;
```

Tạo người dùng khác tương tự, vai trò là `ADMIN`, `MATCHER`, `APPROVER`, `POSTER` hoặc `AUDITOR`. Hiện chưa có màn hình quản lý người dùng.

4. Đăng nhập bằng quản trị viên và tạo một chính sách dung sai mặc định. Chưa có chính sách thì chưa đối chiếu được.

`POSTGRES_PASSWORD` chỉ có tác dụng khi volume dữ liệu được tạo lần đầu. Đổi sau đó thì phải chạy thêm `ALTER USER twm_admin PASSWORD '…'` trong `psql`.

## 4. Sao lưu

Sao lưu hằng ngày và trước mỗi lần cập nhật.

```bash
docker compose exec postgres pg_dump -U twm_admin -d three_way_matching -Fc -f /tmp/tmw.dump
docker compose cp postgres:/tmp/tmw.dump ./tmw_backup_YYYYMMDD.dump
```

Đừng dùng `pg_dump … > file` trong Windows PowerShell 5.1: phép chuyển hướng đổi mã hóa và làm hỏng file nhị phân. File `*.dump` đã nằm trong `.gitignore`; hãy chép bản sao ra nơi khác ngoài máy chủ.

## 5. Phục hồi

### 5.1 Phục hồi vào cơ sở dữ liệu mới và kiểm tra

Cơ sở dữ liệu đang chạy không bị ảnh hưởng, nên dùng bước này để diễn tập định kỳ.

```bash
docker compose cp ./tmw_backup_YYYYMMDD.dump postgres:/tmp/restore.dump
docker compose exec postgres createdb -U twm_admin tmw_restore
docker compose exec postgres pg_restore -U twm_admin -d tmw_restore --no-owner --exit-on-error /tmp/restore.dump
docker compose exec postgres psql -U twm_admin -d tmw_restore
```

Chạy các câu kiểm tra sau trong `psql`:

```sql
-- 1. Số dòng các bảng chính, so với bản gốc
SELECT 'purchase_order' AS bang, count(*) FROM purchase_order
UNION ALL SELECT 'goods_receipt', count(*) FROM goods_receipt
UNION ALL SELECT 'invoice', count(*) FROM invoice
UNION ALL SELECT 'match', count(*) FROM match
UNION ALL SELECT 'match_line', count(*) FROM match_line
UNION ALL SELECT 'match_exception', count(*) FROM match_exception
UNION ALL SELECT 'journal_entry', count(*) FROM journal_entry
UNION ALL SELECT 'audit_logs', count(*) FROM audit_logs;

-- 2. Hạn mức khớp tổng dòng đối chiếu: phải ra 0 dòng
SELECT c.po_line_id, c.reserved_qty, c.allocated_qty, s.reserved, s.allocated
FROM po_line_capacity c
LEFT JOIN LATERAL (
    SELECT COALESCE(SUM(matched_qty) FILTER (WHERE allocation_state = 'RESERVED'), 0)  AS reserved,
           COALESCE(SUM(matched_qty) FILTER (WHERE allocation_state = 'ALLOCATED'), 0) AS allocated
    FROM match_line WHERE po_line_id = c.po_line_id) s ON TRUE
WHERE c.reserved_qty <> s.reserved OR c.allocated_qty <> s.allocated;

-- 3. Mỗi đối chiếu đã ghi sổ có đúng một bút toán: phải ra 0 dòng
SELECT m.id FROM match m LEFT JOIN journal_entry j ON j.match_id = m.id
WHERE m.status = 'POSTED' GROUP BY m.id HAVING count(j.match_id) <> 1;
```

### 5.2 Đưa bản phục hồi vào sử dụng

Chỉ làm sau khi 5.1 đạt.

```bash
docker compose stop backend frontend
docker compose exec postgres psql -U twm_admin -d postgres -c "ALTER DATABASE three_way_matching RENAME TO tmw_hong"
docker compose exec postgres psql -U twm_admin -d postgres -c "ALTER DATABASE tmw_restore RENAME TO three_way_matching"
docker compose up -d
```

Giữ `tmw_hong` đến khi đã xác nhận mọi thứ chạy đúng. Khởi động bằng **đúng profile** của môi trường đã sao lưu: bản sao lưu từ `local` mà chạy `demo` thì dữ liệu mẫu bị trùng chính sách mặc định và backend không lên.

### 5.3 Bản sao lưu cũ và migration 202612221540

Cơ sở dữ liệu được tạo khoảng ngày 22–24/12/2026 có thể đã chạy migration `V202612221540__cleanup_duplicate_index_and_idempotency_keys.sql`, nhưng file này không còn trong mã nguồn. Backend khi đó dừng với lỗi:

```
Detected applied migration not resolved locally: 202612221540
```

Sao lưu trước, rồi chạy một lần trong đúng cơ sở dữ liệu bị lỗi:

```sql
DELETE FROM flyway_schema_history WHERE version = '202612221540';
```

Lệnh này chỉ bỏ dòng ghi nhận, không đổi bảng hay dữ liệu nghiệp vụ. Với bản sao lưu ngày 24/12/2026, cấu trúc sau nâng cấp đã được so và tương đương cơ sở dữ liệu tạo mới. Với phiên bản migration khác thì không áp dụng cách này khi chưa so cấu trúc.

### 5.4 Nhật ký diễn tập

| Ngày | Nội dung | Kết quả |
| --- | --- | --- |
| 25/12/2026 | Phục hồi `tmw_backup_20261224.dump` vào PostgreSQL 16, nâng cấp lên mã hiện tại bằng profile `local` | Đạt sau khi xử lý mục 5.3. Đủ 193 PO, 160 GRN, 210 hóa đơn, 8 đối chiếu, 190 ngoại lệ, 2 bút toán, 205 dòng audit; câu kiểm tra 2 và 3 đều 0 dòng |
| 25/12/2026 | Sao lưu lại cơ sở dữ liệu đã nâng cấp, phục hồi lần hai và khởi động backend | Đạt. Kết quả kiểm tra trùng khớp trước và sau; các API đọc chính trả 200 |

Hai lần trên chạy PostgreSQL và backend trực tiếp, không qua Docker Compose. Cần diễn tập lại một lần bằng đúng các lệnh ở 5.1 và ghi thêm vào bảng.

## 6. Xử lý sự cố

### 6.1 Lệch hạn mức

Dấu hiệu: log có `[CAPACITY-DRIFT]` hoặc `last_drift_count` khác 0.

1. Tạm dừng thao tác đối chiếu, sao lưu ngay.
2. Chạy câu kiểm tra 2 ở mục 5.1 để biết dòng PO nào lệch và lệch bao nhiêu.
3. Xem `audit_logs` của các đối chiếu trên dòng PO đó để tìm thao tác gây lệch, đặc biệt là sửa dữ liệu bằng SQL.
4. Chỉ sửa `po_line_capacity` cho khớp tổng dòng đối chiếu sau khi biết nguyên nhân, trong một giao dịch, có người thứ hai kiểm tra và có ghi biên bản.

### 6.2 Người dùng gặp lỗi

| Mã | Ý nghĩa | Cách xử lý |
| --- | --- | --- |
| 409 `LOCK_CONFLICT`, `DEADLOCK_DETECTED` | Dữ liệu đang được giao dịch khác xử lý, hoặc chờ khóa quá 3 giây | Đợi vài giây rồi thử lại; lặp nhiều thì làm mục 6.3 |
| 409 `ALLOCATION_CAPACITY_EXCEEDED` | PO không còn đủ hạn mức | Kiểm tra số lượng, hoặc hủy đối chiếu đang giữ chỗ |
| 412 `VERSION_CONFLICT` | Dữ liệu vừa bị người khác sửa | Tải lại trang rồi thao tác lại |
| 403 `SOD_VIOLATION` | Một người làm hai vai trò phải tách | Chuyển cho người khác duyệt hoặc ghi sổ |
| 503 `DATABASE_TIMEOUT` | Câu lệnh quá 10 giây hoặc hết kết nối | Thử lại; lặp nhiều thì làm mục 6.3 |

### 6.3 Hệ thống chậm, nhiều lỗi khóa hoặc lỗi 503

Trong `psql`, tìm giao dịch đang chặn giao dịch khác:

```sql
SELECT pid, state, now() - xact_start AS thoi_gian, pg_blocking_pids(pid) AS bi_chan_boi, left(query, 100) AS cau_lenh
FROM pg_stat_activity
WHERE datname = current_database() AND state <> 'idle'
ORDER BY xact_start;
```

Kết thúc phiên gây nghẽn bằng `SELECT pg_terminate_backend(<pid>);`; giao dịch dở của phiên đó được hoàn tác. Ứng dụng tự ngắt câu lệnh quá 10 giây và phiên bỏ dở quá 15 giây, nên phiên treo lâu thường đến từ công cụ mở ngoài.

### 6.4 Cần sửa chứng từ đã ghi sổ

Cơ sở dữ liệu chặn sửa, xóa đối chiếu đã ghi sổ, dòng đối chiếu, bút toán và nhật ký kiểm toán. Đây là chủ đích: không tắt trigger để sửa. Lập bút toán điều chỉnh trong phần mềm kế toán.

### 6.5 Nghi lộ `JWT_SECRET`

Đổi `JWT_SECRET` trong `.env`, chạy `docker compose up -d backend`. Mọi phiên đăng nhập cũ mất hiệu lực ngay. Token bình thường có hạn 24 giờ.

## 7. Cấu hình hay dùng

| Biến | Mặc định | Tác dụng |
| --- | --- | --- |
| `DB_POOL_MAX_SIZE` | 25 | Số kết nối tối đa tới PostgreSQL |
| `DB_LOCK_TIMEOUT_MS` | 3000 | Thời gian chờ khóa của mỗi kết nối |
| `ALLOCATION_LOCK_TIMEOUT_MS` | 3000 | Thời gian chờ khóa khi giữ chỗ hạn mức |
| `ALLOCATION_RECONCILIATION_CRON` | `0 0/15 * * * *` | Lịch đối soát hạn mức |
| `LOG_STRUCTURED_FORMAT` | `logstash` | Định dạng log |

`docker-compose.yml` hiện chỉ chuyển `LOG_STRUCTURED_FORMAT` vào container. Muốn đổi các biến còn lại thì thêm vào mục `environment` của dịch vụ `backend`.
