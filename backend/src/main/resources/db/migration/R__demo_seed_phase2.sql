-- ============================================================================
-- SEED DATA ĐỢT 2 - THREE-WAY MATCHING SYSTEM (IDEMPOTENT)
-- Mật khẩu chung cho tất cả tài khoản demo: Demo@123
-- ============================================================================

-- 1. TÀI KHOẢN & PHÂN QUYỀN (PHỤC VỤ TEST ROLE GUARD & SEGREGATION OF DUTIES)
INSERT INTO app_user (id, username, password_hash, status, version, created_at, updated_at)
VALUES
    ('10000000-0000-0000-0000-000000000001', 'admin_demo',      '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', 'ACTIVE', 0, NOW(), NOW()),
    ('10000000-0000-0000-0000-000000000002', 'buyer_demo',      '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', 'ACTIVE', 0, NOW(), NOW()),
    ('10000000-0000-0000-0000-000000000003', 'accountant_demo', '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', 'ACTIVE', 0, NOW(), NOW()),
    ('10000000-0000-0000-0000-000000000004', 'matcher_demo',    '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', 'ACTIVE', 0, NOW(), NOW()),
    ('10000000-0000-0000-0000-000000000005', 'approver_demo',   '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', 'ACTIVE', 0, NOW(), NOW())
ON CONFLICT (id) DO NOTHING;

INSERT INTO user_role (user_id, role)
VALUES
    ('10000000-0000-0000-0000-000000000001', 'ADMIN'),
    ('10000000-0000-0000-0000-000000000002', 'BUYER'),
    ('10000000-0000-0000-0000-000000000003', 'ACCOUNTANT'),
    ('10000000-0000-0000-0000-000000000004', 'MATCHER'),
    ('10000000-0000-0000-0000-000000000005', 'APPROVER')
ON CONFLICT DO NOTHING;

-- 2. NHÀ CUNG CẤP (MASTER DATA)
INSERT INTO supplier (id, code, name, tax_code, address, version, created_at, updated_at)
VALUES
    ('20000000-0000-0000-0000-000000000001', 'SUP-DEMO-001', 'Công ty TNHH Thiết Bị Công Nghiệp Sài Gòn', '0301234567',     'Quận 1, TP. Hồ Chí Minh',       0, NOW(), NOW()),
    ('20000000-0000-0000-0000-000000000002', 'SUP-DEMO-002', 'Công ty Cổ Phần Vật Tư Thành Mỹ',          '0109876543-001', 'Bình Thạnh, TP. Hồ Chí Minh',   0, NOW(), NOW()),
    ('20000000-0000-0000-0000-000000000003', 'SUP-DEMO-003', 'Công ty TNHH Dịch Vụ Hạ Tầng Cloud Việt',  '0315556668',     'TP. Thủ Đức, TP. Hồ Chí Minh',  0, NOW(), NOW())
ON CONFLICT (id) DO NOTHING;

-- 3. CHÍNH SÁCH DUNG SAI (3-WAY MẶC ĐỊNH & 2-WAY CHO DỊCH VỤ)
INSERT INTO tolerance_policy (
    id, name, supplier_id, item_category, min_amount, max_amount,
    qty_tolerance_pct, price_tolerance_pct, amount_tolerance_abs,
    require_grn, is_default, active, version, created_at, updated_at
)
VALUES
    (
        '30000000-0000-0000-0000-000000000001',
        'Chính sách 3-Way mặc định toàn hệ thống',
        NULL, NULL, NULL, NULL,
        2.0000, 1.5000, 10000.0000,
        TRUE, TRUE, TRUE, 0, NOW(), NOW()
    ),
    (
        '30000000-0000-0000-0000-000000000002',
        'Chính sách 2-Way dịch vụ (Không cần GRN)',
        '20000000-0000-0000-0000-000000000003', NULL, NULL, NULL,
        0.0000, 1.0000, 5000.0000,
        FALSE, FALSE, TRUE, 0, NOW(), NOW()
    )
ON CONFLICT (id) DO NOTHING;

-- 4. ĐƠN ĐẶT HÀNG (PO) & HẠN MỨC DÒNG PO (PO_LINE_CAPACITY)
-- PO-001: Kịch bản 1 - Happy Path 3-Way (100 cái, đã nhập kho đủ 100, chờ khớp HĐ 100)
-- PO-002: Kịch bản 2 - Thanh tiến trình hạn mức (100 cái: Allocated=40, Reserved=25, Available=35)
-- PO-003: Kịch bản 3 - Vượt dung sai (50 cái @ 500k, GRN nhận 45, HĐ xuất 50 @ 550k -> Lệch SL & Giá)
-- PO-004: Kịch bản 4 - Khớp 2 chiều không cần GRN (12 tháng dịch vụ @ 2,000,000)
INSERT INTO purchase_order (id, po_number, supplier_id, order_date, currency, status, total_amount, version, created_at, updated_at)
VALUES
    ('40000000-0000-0000-0000-000000000001', 'PO-DEMO-2026-001', '20000000-0000-0000-0000-000000000001', '2026-11-10', 'VND', 'OPEN', 11000000.0000, 0, NOW(), NOW()),
    ('40000000-0000-0000-0000-000000000002', 'PO-DEMO-2026-002', '20000000-0000-0000-0000-000000000001', '2026-11-12', 'VND', 'OPEN', 22000000.0000, 0, NOW(), NOW()),
    ('40000000-0000-0000-0000-000000000003', 'PO-DEMO-2026-003', '20000000-0000-0000-0000-000000000002', '2026-11-15', 'VND', 'OPEN', 27500000.0000, 0, NOW(), NOW()),
    ('40000000-0000-0000-0000-000000000004', 'PO-DEMO-2026-004', '20000000-0000-0000-0000-000000000003', '2026-11-18', 'VND', 'OPEN', 26400000.0000, 0, NOW(), NOW())
ON CONFLICT (id) DO NOTHING;

INSERT INTO po_line (id, purchase_order_id, line_no, item_code, description, ordered_qty, unit_price, vat_rate, line_amount, created_at, updated_at)
VALUES
    ('41000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001', 1, 'MOTOR-SERVO-2KW', 'Động cơ Servo 2.2kW chuẩn công nghiệp', 100.0000, 100000.0000,  0.1000, 10000000.0000, NOW(), NOW()),
    ('41000000-0000-0000-0000-000000000002', '40000000-0000-0000-0000-000000000002', 1, 'SENSOR-OPT-50',   'Cảm biến quang học công nghiệp',        100.0000, 200000.0000,  0.1000, 20000000.0000, NOW(), NOW()),
    ('41000000-0000-0000-0000-000000000003', '40000000-0000-0000-0000-000000000003', 1, 'VALVE-HYD-100',   'Van thủy lực áp suất cao',              50.0000, 500000.0000,  0.1000, 25000000.0000, NOW(), NOW()),
    ('41000000-0000-0000-0000-000000000004', '40000000-0000-0000-0000-000000000004', 1, 'SVC-CLOUD-PRO',   'Gói hạ tầng Cloud Server theo tháng',    12.0000, 2000000.0000, 0.1000, 24000000.0000, NOW(), NOW())
ON CONFLICT (id) DO NOTHING;

INSERT INTO po_line_capacity (
    po_line_id, ordered_qty, ordered_amount, received_qty, received_amount,
    reserved_qty, reserved_amount, allocated_qty, allocated_amount, version, updated_at
)
VALUES
    -- PO-001: Nhập kho đủ 100, chưa giữ chỗ/hạch toán
    ('41000000-0000-0000-0000-000000000001', 100.0000, 10000000.0000, 100.0000, 10000000.0000,  0.0000,       0.0000,  0.0000,       0.0000, 1, NOW()),
    -- PO-002: Đã hạch toán 40, đang giữ chỗ 25, còn lại 35 -> Hiển thị thanh tiến trình 3 phân đoạn
    ('41000000-0000-0000-0000-000000000002', 100.0000, 20000000.0000,  80.0000, 16000000.0000, 25.0000, 5000000.0000, 40.0000, 8000000.0000, 2, NOW()),
    -- PO-003: Đặt 50 nhưng kho chỉ thực nhận 45
    ('41000000-0000-0000-0000-000000000003',  50.0000, 25000000.0000,  45.0000, 22500000.0000,  0.0000,       0.0000,  0.0000,       0.0000, 1, NOW()),
    -- PO-004: Dịch vụ 2-Way (không cần nhập kho)
    ('41000000-0000-0000-0000-000000000004',  12.0000, 24000000.0000,   0.0000,        0.0000,  0.0000,       0.0000,  0.0000,       0.0000, 0, NOW())
ON CONFLICT (po_line_id) DO NOTHING;

-- 5. PHIẾU NHẬP KHO (GRN)
INSERT INTO goods_receipt (id, grn_number, purchase_order_id, received_date, notes, created_by, created_at, updated_at)
VALUES
    ('50000000-0000-0000-0000-000000000001', 'GRN-DEMO-2026-001', '40000000-0000-0000-0000-000000000001', '2026-11-11', 'Nhập đủ 100 động cơ đạt kiểm định',   '10000000-0000-0000-0000-000000000002', NOW(), NOW()),
    ('50000000-0000-0000-0000-000000000002', 'GRN-DEMO-2026-002', '40000000-0000-0000-0000-000000000002', '2026-11-13', 'Nhập kho đợt 1 (80/100 cảm biến)',     '10000000-0000-0000-0000-000000000002', NOW(), NOW()),
    ('50000000-0000-0000-0000-000000000003', 'GRN-DEMO-2026-003', '40000000-0000-0000-0000-000000000003', '2026-11-16', 'Thiếu 5 van thủy lực so với phiếu giao', '10000000-0000-0000-0000-000000000002', NOW(), NOW())
ON CONFLICT (id) DO NOTHING;

INSERT INTO goods_receipt_line (id, goods_receipt_id, po_line_id, received_qty, notes, created_at)
VALUES
    ('51000000-0000-0000-0000-000000000001', '50000000-0000-0000-0000-000000000001', '41000000-0000-0000-0000-000000000001', 100.0000, NULL, NOW()),
    ('51000000-0000-0000-0000-000000000002', '50000000-0000-0000-0000-000000000002', '41000000-0000-0000-0000-000000000002',  80.0000, NULL, NOW()),
    ('51000000-0000-0000-0000-000000000003', '50000000-0000-0000-0000-000000000003', '41000000-0000-0000-0000-000000000003',  45.0000, 'Thiếu 5 cái', NOW())
ON CONFLICT (id) DO NOTHING;

-- 6. HÓA ĐƠN (INVOICES) CHO CÁC KỊCH BẢN DEMO
INSERT INTO invoice (
    id, supplier_id, purchase_order_id, invoice_series, invoice_number, issue_date,
    currency, status, subtotal, vat_amount, total, created_by, version, created_at, updated_at
)
VALUES
    -- INV-001: Khớp 100% với PO-001 & GRN-001 (Sẵn sàng chạy 3-Way Match -> APPROVED -> POSTED)
    ('60000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001', '1C26TAA', '0000001', '2026-11-12', 'VND', 'RECEIVED', 10000000.0000, 1000000.0000, 11000000.0000, '10000000-0000-0000-0000-000000000003', 0, NOW(), NOW()),
    -- INV-002A: Đã POSTED 40 cái của PO-002 (tương ứng allocated_qty = 40)
    ('60000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000002', '1C26TAA', '0000002', '2026-11-14', 'VND', 'POSTED',    8000000.0000,  800000.0000,  8800000.0000, '10000000-0000-0000-0000-000000000003', 3, NOW(), NOW()),
    -- INV-002B: Đang MATCHED 25 cái của PO-002 (tương ứng reserved_qty = 25, chờ APPROVER duyệt)
    ('60000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000002', '1C26TAA', '0000003', '2026-11-15', 'VND', 'MATCHED',   5000000.0000,  500000.0000,  5500000.0000, '10000000-0000-0000-0000-000000000003', 1, NOW(), NOW()),
    -- INV-003: Xuất 50 cái @ 550k (trong khi GRN chỉ có 45 và PO giá 500k) -> Vượt dung sai
    ('60000000-0000-0000-0000-000000000004', '20000000-0000-0000-0000-000000000002', '40000000-0000-0000-0000-000000000003', '1C26TBB', '0000101', '2026-11-17', 'VND', 'RECEIVED', 27500000.0000, 2750000.0000, 30250000.0000, '10000000-0000-0000-0000-000000000003', 0, NOW(), NOW()),
    -- INV-004: Hóa đơn dịch vụ 2-Way (6 tháng @ 2,000,000) -> Khớp 2 chiều không cần GRN
    ('60000000-0000-0000-0000-000000000005', '20000000-0000-0000-0000-000000000003', '40000000-0000-0000-0000-000000000004', '2C26TCC', '0000501', '2026-11-20', 'VND', 'RECEIVED', 12000000.0000, 1200000.0000, 13200000.0000, '10000000-0000-0000-0000-000000000003', 0, NOW(), NOW())
ON CONFLICT (id) DO NOTHING;

INSERT INTO invoice_line (
    id, invoice_id, line_no, po_line_id, item_code, description,
    qty, unit_price, vat_rate, line_amount, vat_amount, total_amount, created_at
)
VALUES
    ('61000000-0000-0000-0000-000000000001', '60000000-0000-0000-0000-000000000001', 1, '41000000-0000-0000-0000-000000000001', 'MOTOR-SERVO-2KW', 'Động cơ Servo 2.2kW',           100.0000,  100000.0000, 0.1000, 10000000.0000, 1000000.0000, 11000000.0000, NOW()),
    ('61000000-0000-0000-0000-000000000002', '60000000-0000-0000-0000-000000000002', 1, '41000000-0000-0000-0000-000000000002', 'SENSOR-OPT-50',   'Cảm biến quang học (Đợt 1)',     40.0000,  200000.0000, 0.1000,  8000000.0000,  800000.0000,  8800000.0000, NOW()),
    ('61000000-0000-0000-0000-000000000003', '60000000-0000-0000-0000-000000000003', 1, '41000000-0000-0000-0000-000000000002', 'SENSOR-OPT-50',   'Cảm biến quang học (Đợt 2)',     25.0000,  200000.0000, 0.1000,  5000000.0000,  500000.0000,  5500000.0000, NOW()),
    ('61000000-0000-0000-0000-000000000004', '60000000-0000-0000-0000-000000000004', 1, '41000000-0000-0000-0000-000000000003', 'VALVE-HYD-100',   'Van thủy lực áp suất cao',       50.0000,  550000.0000, 0.1000, 27500000.0000, 2750000.0000, 30250000.0000, NOW()),
    ('61000000-0000-0000-0000-000000000005', '60000000-0000-0000-0000-000000000005', 1, '41000000-0000-0000-0000-000000000004', 'SVC-CLOUD-PRO',   'Dịch vụ Cloud Server 6 tháng',    6.0000, 2000000.0000, 0.1000, 12000000.0000, 1200000.0000, 13200000.0000, NOW())
ON CONFLICT (id) DO NOTHING;