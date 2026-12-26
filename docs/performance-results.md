# Kết quả kiểm thử tải

## 1. Mô hình tải và ngưỡng

Ngưỡng nằm sẵn trong `perf/k6/phase5-stress.js`, đặt trước khi chạy: p95 dưới 1500 ms, không có lỗi 5xx, không có deadlock, hạn mức không lệch.

| Kịch bản | Tải | Kỳ vọng |
| --- | --- | --- |
| Đối chiếu tự động tranh chấp một dòng PO | 50 người dùng cùng lúc, mỗi người 10 đơn vị, hạn mức 100 | 10 hóa đơn `MATCHED`, 40 `EXCEPTION` |
| Ghép tay tranh chấp một dòng PO | 50 người dùng cùng lúc, mỗi người 10 đơn vị, hạn mức 100 | 10 lần `201`, 40 lần `409 ALLOCATION_CAPACITY_EXCEEDED` |
| Ghép tay hai dòng PO theo thứ tự ngược nhau | 20 người dùng, 40 lượt | 40 lần `201`, không deadlock |
| Ghi sổ song song | 10 người dùng | 10 lần `200` |

Hai kịch bản đầu khác nhau về mã trả về: đối chiếu tự động luôn trả `201` và ghi ngoại lệ `CAPACITY_EXCEEDED` cho hóa đơn; ghép tay từ chối ngay bằng `409`.

## 2. Kết quả đêm 25/12/2026

Năm lượt liên tiếp trên cùng cơ sở dữ liệu, backend vừa khởi động trước lượt 1.

| Lượt | Trung vị (ms) | p90 (ms) | p95 (ms) | Lớn nhất (ms) | Đạt ngưỡng |
| --- | ---: | ---: | ---: | ---: | --- |
| 1 | 37 | 736 | 845 | 1420 | Đạt |
| 2 | 25 | 493 | 580 | 995 | Đạt |
| 3 | 14 | 405 | 464 | 607 | Đạt |
| 4 | 14 | 286 | 355 | 605 | Đạt |
| 5 | 10 | 309 | 390 | 576 | Đạt |

- Cả năm lượt đều ra đúng số lượng kỳ vọng ở mọi kịch bản, 250/250 phép kiểm tra đạt, 0 lỗi 5xx, 0 deadlock.
- Sau mỗi lượt, cả hai dòng PO tranh chấp đều giữ đúng 100 trên 100. Sau lượt 5, truy vấn đối soát toàn bộ báo 0 dòng lệch.
- Số liệu gồm cả các yêu cầu tuần tự ở bước chuẩn bị dữ liệu (khoảng 180 trong 336 yêu cầu mỗi lượt), nên trung vị thấp hơn trung vị lúc tranh chấp.

## 3. Môi trường và giới hạn

Máy ảo 2 nhân Intel Xeon 2,3 GHz, RAM 7 GB; PostgreSQL 16, backend (profile `local`, JDK 21) và k6 1.3.0 chạy chung một máy, không qua Docker. Kết quả chứng minh tính đúng đắn khi tranh chấp và cho mức tham khảo về tốc độ. Đây chưa phải số đo trên máy trình diễn: hãy chạy lại trên máy đó và thêm một mục kết quả.

## 4. Chạy lại

```bash
SPRING_PROFILES_ACTIVE=local APP_SEED_BATCH4_ENABLED=false docker compose up --build -d
k6 run perf/k6/phase5-stress.js
```

Lệnh trên viết cho bash; trên PowerShell xem [hướng dẫn kiểm thử, mục 2.3 và 2.4](test-guide.md#23-api-đầu-cuối-newman).

Dùng cơ sở dữ liệu riêng cho kiểm thử, vì mỗi lượt thêm khoảng 150 hóa đơn. `BASE_URL` mặc định là `http://localhost:8080/api`.
