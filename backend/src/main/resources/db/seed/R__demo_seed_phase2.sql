BEGIN;

-- ============================================================================
-- SEED DATA ĐỢT 2 - THREE-WAY MATCHING SYSTEM (IDEMPOTENT)
-- Tài khoản demo dùng chung mật khẩu của user 'admin' (mặc định: Admin@123)
-- ============================================================================

-- 1. TÀI KHOẢN & PHÂN QUYỀN
WITH default_pwd AS (
    SELECT COALESCE(
        (SELECT password_hash FROM app_user WHERE username = 'admin' LIMIT 1),
        '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy'
    ) AS hash
)
INSERT INTO app_user (id, username, password_hash, status, created_at, updated_at)
SELECT v.id, v.username, default_pwd.hash, 'ACTIVE', NOW(), NOW()
FROM default_pwd
CROSS JOIN (
    VALUES
        ('10000000-0000-0000-0000-000000000001'::uuid, 'admin_demo'),
        ('10000000-0000-0000-0000-000000000002'::uuid, 'matcher_demo'),
        ('10000000-0000-0000-0000-000000000003'::uuid, 'approver_demo'),
        ('10000000-0000-0000-0000-000000000004'::uuid, 'poster_demo'),
        ('10000000-0000-0000-0000-000000000005'::uuid, 'auditor_demo')
) AS v(id, username)
ON CONFLICT (id) DO NOTHING;

INSERT INTO user_role (user_id, role)
VALUES
    ('10000000-0000-0000-0000-000000000001', 'ADMIN'),
    ('10000000-0000-0000-0000-000000000002', 'MATCHER'),
    ('10000000-0000-0000-0000-000000000003', 'APPROVER'),
    ('10000000-0000-0000-0000-000000000004', 'POSTER'),
    ('10000000-0000-0000-0000-000000000005', 'AUDITOR')
ON CONFLICT DO NOTHING;

-- 2. NHÀ CUNG CẤP (MASTER DATA)
INSERT INTO supplier (id, code, name, tax_code, address, version, created_at, updated_at)
VALUES
    ('20000000-0000-0000-0000-000000000001', 'SUP-DEMO-001', 'Công ty TNHH Thiết Bị Công Nghiệp Sài Gòn', '0301234567',     'Quận 1, TP. Hồ Chí Minh',      0, NOW(), NOW()),
    ('20000000-0000-0000-0000-000000000002', 'SUP-DEMO-002', 'Công ty Cổ Phần Vật Tư Thành Mỹ',          '0109876543-001', 'Bình Thạnh, TP. Hồ Chí Minh',  0, NOW(), NOW()),
    ('20000000-0000-0000-0000-000000000003', 'SUP-DEMO-003', 'Công ty TNHH Dịch Vụ Hạ Tầng Cloud Việt',  '0315556668',     'TP. Thủ Đức, TP. Hồ Chí Minh', 0, NOW(), NOW())
ON CONFLICT (id) DO NOTHING;

-- 3. CHÍNH SÁCH DUNG SAI (Cột is_active)
INSERT INTO tolerance_policy (
    id, name, supplier_id, item_category, min_amount, max_amount,
    qty_tolerance_pct, price_tolerance_pct, amount_tolerance_abs,
    require_grn, is_default, is_active, version, created_at, updated_at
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

-- 4. ĐƠN ĐẶT HÀNG (PO) & DÒNG PO
INSERT INTO purchase_order (id, po_number, supplier_id, order_date, currency, total_amount, status, version, created_at, updated_at)
VALUES
    ('40000000-0000-0000-0000-000000000001', 'PO-DEMO-2026-001', '20000000-0000-0000-0000-000000000001', '2026-11-10', 'VND', 11000000.0000, 'OPEN',   0, NOW(), NOW()),
    ('40000000-0000-0000-0000-000000000002', 'PO-DEMO-2026-002', '20000000-0000-0000-0000-000000000001', '2026-11-12', 'VND', 22000000.0000, 'OPEN',   0, NOW(), NOW()),
    ('40000000-0000-0000-0000-000000000003', 'PO-DEMO-2026-003', '20000000-0000-0000-0000-000000000002', '2026-11-15', 'VND', 27500000.0000, 'OPEN',   0, NOW(), NOW()),
    ('40000000-0000-0000-0000-000000000004', 'PO-DEMO-2026-004', '20000000-0000-0000-0000-000000000003', '2026-11-18', 'VND', 26400000.0000, 'OPEN',   0, NOW(), NOW()),
    ('40000000-0000-0000-0000-000000000005', 'PO-DEMO-2026-005', '20000000-0000-0000-0000-000000000001', '2026-11-20', 'VND', 19800000.0000, 'OPEN',   0, NOW(), NOW()),
    ('40000000-0000-0000-0000-000000000006', 'PO-DEMO-2026-006', '20000000-0000-0000-0000-000000000002', '2026-11-01', 'VND',  5500000.0000, 'CLOSED', 1, NOW(), NOW())
ON CONFLICT (id) DO NOTHING;

INSERT INTO po_line (id, purchase_order_id, line_no, item_code, description, ordered_qty, unit_price, vat_rate, created_at, updated_at)
VALUES
    ('41000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001', 1, 'MOTOR-SERVO-2KW', 'Động cơ Servo 2.2kW chuẩn công nghiệp', 100.0000,  100000.0000, 0.1000, NOW(), NOW()),
    ('41000000-0000-0000-0000-000000000002', '40000000-0000-0000-0000-000000000002', 1, 'SENSOR-OPT-50',   'Cảm biến quang học công nghiệp',        100.0000,  200000.0000, 0.1000, NOW(), NOW()),
    ('41000000-0000-0000-0000-000000000003', '40000000-0000-0000-0000-000000000003', 1, 'VALVE-HYD-100',   'Van thủy lực áp suất cao',               50.0000,  500000.0000, 0.1000, NOW(), NOW()),
    ('41000000-0000-0000-0000-000000000004', '40000000-0000-0000-0000-000000000004', 1, 'SVC-CLOUD-PRO',   'Gói hạ tầng Cloud Server theo tháng',     12.0000, 2000000.0000, 0.1000, NOW(), NOW()),
    ('41000000-0000-0000-0000-000000000005', '40000000-0000-0000-0000-000000000005', 1, 'PLC-CTRL-S7',     'Bộ điều khiển lập trình PLC',            60.0000,  300000.0000, 0.1000, NOW(), NOW()),
    ('41000000-0000-0000-0000-000000000006', '40000000-0000-0000-0000-000000000006', 1, 'CABLE-IND-10M',   'Cáp tín hiệu chống nhiễu 10m',           50.0000,  100000.0000, 0.1000, NOW(), NOW())
ON CONFLICT (id) DO NOTHING;

-- 5. HẠN MỨC DÒNG PO (PO_LINE_CAPACITY)
INSERT INTO po_line_capacity (
    po_line_id, ordered_qty, allocated_qty, reserved_qty, received_qty,
    ordered_amount, allocated_amount, reserved_amount, received_amount, version
)
VALUES
    ('41000000-0000-0000-0000-000000000001', 100.0000,  0.0000,  0.0000, 100.0000, 10000000.0000,       0.0000,       0.0000, 10000000.0000, 1),
    ('41000000-0000-0000-0000-000000000002', 100.0000,  0.0000,  0.0000,  80.0000, 20000000.0000,       0.0000,       0.0000, 16000000.0000, 1),
    ('41000000-0000-0000-0000-000000000003',  50.0000,  0.0000,  0.0000,  45.0000, 25000000.0000,       0.0000,       0.0000, 22500000.0000, 1),
    ('41000000-0000-0000-0000-000000000004',  12.0000,  0.0000,  0.0000,   0.0000, 24000000.0000,       0.0000,       0.0000,        0.0000, 0),
    ('41000000-0000-0000-0000-000000000005',  60.0000,  0.0000,  0.0000,  60.0000, 18000000.0000,       0.0000,       0.0000, 18000000.0000, 1),
    ('41000000-0000-0000-0000-000000000006',  50.0000,  0.0000,  0.0000,   0.0000,  5000000.0000,       0.0000,       0.0000,        0.0000, 0)
ON CONFLICT (po_line_id) DO NOTHING;

-- 6. PHIẾU NHẬP KHO (GRN)
INSERT INTO goods_receipt (id, grn_number, purchase_order_id, received_date, notes, created_by, version, created_at, updated_at)
VALUES
    ('50000000-0000-0000-0000-000000000001', 'GRN-DEMO-2026-001', '40000000-0000-0000-0000-000000000001', '2026-11-11', 'Nhập đủ 100 động cơ đạt kiểm định',   '10000000-0000-0000-0000-000000000002', 0, NOW(), NOW()),
    ('50000000-0000-0000-0000-000000000002', 'GRN-DEMO-2026-002', '40000000-0000-0000-0000-000000000002', '2026-11-13', 'Nhập kho đợt 1 (80/100 cảm biến)',     '10000000-0000-0000-0000-000000000002', 0, NOW(), NOW()),
    ('50000000-0000-0000-0000-000000000003', 'GRN-DEMO-2026-003', '40000000-0000-0000-0000-000000000003', '2026-11-16', 'Thiếu 5 van thủy lực so với phiếu giao', '10000000-0000-0000-0000-000000000002', 0, NOW(), NOW()),
    ('50000000-0000-0000-0000-000000000004', 'GRN-DEMO-2026-004', '40000000-0000-0000-0000-000000000005', '2026-11-21', 'Nhập đủ 60 bộ điều khiển PLC',         '10000000-0000-0000-0000-000000000002', 0, NOW(), NOW())
ON CONFLICT (id) DO NOTHING;

INSERT INTO goods_receipt_line (id, goods_receipt_id, po_line_id, received_qty, notes, created_at, updated_at)
VALUES
    ('51000000-0000-0000-0000-000000000001', '50000000-0000-0000-0000-000000000001', '41000000-0000-0000-0000-000000000001', 100.0000, NULL,          NOW(), NOW()),
    ('51000000-0000-0000-0000-000000000002', '50000000-0000-0000-0000-000000000002', '41000000-0000-0000-0000-000000000002',  80.0000, NULL,          NOW(), NOW()),
    ('51000000-0000-0000-0000-000000000003', '50000000-0000-0000-0000-000000000003', '41000000-0000-0000-0000-000000000003',  45.0000, 'Thiếu 5 cái', NOW(), NOW()),
    ('51000000-0000-0000-0000-000000000004', '50000000-0000-0000-0000-000000000004', '41000000-0000-0000-0000-000000000005',  60.0000, NULL,          NOW(), NOW())
ON CONFLICT (id) DO NOTHING;

-- 7. HÓA ĐƠN (INVOICES) CHO CÁC KỊCH BẢN DEMO
INSERT INTO invoice (
    id, supplier_id, purchase_order_id, invoice_series, invoice_number, issue_date,
    currency, status, subtotal, vat_amount, total,
    created_by, approved_by, posted_by, status_reason, version, created_at, updated_at
)
VALUES
    -- INV-001: Khớp 100% với PO-001 & GRN-001 (Sẵn sàng chạy 3-Way Match)
    ('60000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001', '1C26TAA', '0000001', '2026-11-12', 'VND', 'RECEIVED', 10000000.0000, 1000000.0000, 11000000.0000, '10000000-0000-0000-0000-000000000002', NULL, NULL, NULL, 0, NOW(), NOW()),
    -- INV-002A: Đã POSTED 40 cái của PO-002 (tương ứng allocated_qty = 40)
    ('60000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000002', '1C26TAA', '0000002', '2026-11-14', 'VND', 'POSTED',    8000000.0000,  800000.0000,  8800000.0000, '10000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000003', '10000000-0000-0000-0000-000000000004', NULL, 3, NOW(), NOW()),
    -- INV-002B: Đang MATCHED 25 cái của PO-002 (tương ứng reserved_qty = 25, chờ APPROVER duyệt)
    ('60000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000002', '1C26TAA', '0000003', '2026-11-15', 'VND', 'MATCHED',   5000000.0000,  500000.0000,  5500000.0000, '10000000-0000-0000-0000-000000000002', NULL, NULL, NULL, 1, NOW(), NOW()),
    -- INV-003: Xuất 50 cái @ 550k (trong khi GRN chỉ có 45 và PO giá 500k) -> Vượt dung sai
    ('60000000-0000-0000-0000-000000000004', '20000000-0000-0000-0000-000000000002', '40000000-0000-0000-0000-000000000003', '1C26TBB', '0000101', '2026-11-17', 'VND', 'RECEIVED', 27500000.0000, 2750000.0000, 30250000.0000, '10000000-0000-0000-0000-000000000002', NULL, NULL, NULL, 0, NOW(), NOW()),
    -- INV-004: Hóa đơn dịch vụ 2-Way (6 tháng @ 2,000,000) -> Khớp 2 chiều không cần GRN
    ('60000000-0000-0000-0000-000000000005', '20000000-0000-0000-0000-000000000003', '40000000-0000-0000-0000-000000000004', '2C26TCC', '0000501', '2026-11-20', 'VND', 'RECEIVED', 12000000.0000, 1200000.0000, 13200000.0000, '10000000-0000-0000-0000-000000000002', NULL, NULL, NULL, 0, NOW(), NOW())
ON CONFLICT (id) DO NOTHING;

INSERT INTO invoice_line (
    id, invoice_id, po_line_id, line_no, item_code, description,
    qty, matched_qty, unit_price, vat_rate, created_at, updated_at
)
VALUES
    ('61000000-0000-0000-0000-000000000001', '60000000-0000-0000-0000-000000000001', '41000000-0000-0000-0000-000000000001', 1, 'MOTOR-SERVO-2KW', 'Động cơ Servo 2.2kW',           100.0000,  0.0000,  100000.0000, 0.1000, NOW(), NOW()),
    ('61000000-0000-0000-0000-000000000002', '60000000-0000-0000-0000-000000000002', '41000000-0000-0000-0000-000000000002', 1, 'SENSOR-OPT-50',   'Cảm biến quang học (Đợt 1)',     40.0000, 40.0000,  200000.0000, 0.1000, NOW(), NOW()),
    ('61000000-0000-0000-0000-000000000003', '60000000-0000-0000-0000-000000000003', '41000000-0000-0000-0000-000000000002', 1, 'SENSOR-OPT-50',   'Cảm biến quang học (Đợt 2)',     25.0000, 25.0000,  200000.0000, 0.1000, NOW(), NOW()),
    ('61000000-0000-0000-0000-000000000004', '60000000-0000-0000-0000-000000000004', '41000000-0000-0000-0000-000000000003', 1, 'VALVE-HYD-100',   'Van thủy lực áp suất cao',       50.0000,  0.0000,  550000.0000, 0.1000, NOW(), NOW()),
    ('61000000-0000-0000-0000-000000000005', '60000000-0000-0000-0000-000000000005', '41000000-0000-0000-0000-000000000004', 1, 'SVC-CLOUD-PRO',   'Dịch vụ Cloud Server 6 tháng',    6.0000,  0.0000, 2000000.0000, 0.1000, NOW(), NOW())
ON CONFLICT (id) DO NOTHING;

-- 8. ĐỐI CHIẾU VÀ BÚT TOÁN CHO INV-002A (ĐÃ GHI SỔ) VÀ INV-002B (CHỜ DUYỆT)
-- Bỏ qua nếu hai hóa đơn này đã được xử lý khác đi, hoặc PO-002 không còn đủ hạn mức.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM invoice WHERE id = '60000000-0000-0000-0000-000000000002' AND status = 'POSTED')
       AND EXISTS (SELECT 1 FROM invoice WHERE id = '60000000-0000-0000-0000-000000000003' AND status = 'MATCHED')
       AND NOT EXISTS (SELECT 1 FROM match WHERE invoice_id IN
            ('60000000-0000-0000-0000-000000000002', '60000000-0000-0000-0000-000000000003'))
       AND (SELECT COALESCE(SUM(matched_qty), 0) FROM match_line
            WHERE po_line_id = '41000000-0000-0000-0000-000000000002'
              AND allocation_state IN ('RESERVED', 'ALLOCATED')) <= 35 THEN

        INSERT INTO match (id, invoice_id, status, source, allocation_state, overall_confidence,
                           tolerance_policy_id, summary_reason, proposed_by, approved_by, approved_at, version)
        VALUES
            ('70000000-0000-0000-0000-000000000002', '60000000-0000-0000-0000-000000000002', 'APPROVED', 'AUTO', 'ALLOCATED', 1.0000,
             '30000000-0000-0000-0000-000000000001', 'Khớp đủ 40 cảm biến (đợt 1)',
             '10000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000003', NOW(), 2),
            ('70000000-0000-0000-0000-000000000003', '60000000-0000-0000-0000-000000000003', 'PROPOSED', 'AUTO', 'RESERVED', 1.0000,
             '30000000-0000-0000-0000-000000000001', 'Khớp đủ 25 cảm biến (đợt 2), chờ duyệt',
             '10000000-0000-0000-0000-000000000002', NULL, NULL, 0);

        INSERT INTO match_line (id, match_id, line_no, invoice_line_id, po_id, po_line_id, grn_line_id, match_type,
                                matched_qty, invoice_unit_price, po_unit_price, matched_amount, reference_qty,
                                qty_variance, qty_variance_pct, price_variance, price_variance_pct, amount_variance,
                                within_tolerance, confidence_score, allocation_state)
        SELECT v.id, v.match_id, 1, v.invoice_line_id,
               '40000000-0000-0000-0000-000000000002', '41000000-0000-0000-0000-000000000002',
               '51000000-0000-0000-0000-000000000002', 'THREE_WAY',
               v.qty, 200000, 200000, v.qty * 200000, v.qty, 0, 0, 0, 0, 0, TRUE, 1.0000, v.state
        FROM (VALUES
            ('71000000-0000-0000-0000-000000000002'::uuid, '70000000-0000-0000-0000-000000000002'::uuid,
             '61000000-0000-0000-0000-000000000002'::uuid, 40.0000, 'ALLOCATED'),
            ('71000000-0000-0000-0000-000000000003'::uuid, '70000000-0000-0000-0000-000000000003'::uuid,
             '61000000-0000-0000-0000-000000000003'::uuid, 25.0000, 'RESERVED')
        ) AS v(id, match_id, invoice_line_id, qty, state);

        -- Dòng đối chiếu không thêm được vào đối chiếu đã POSTED nên chuyển trạng thái sau cùng
        UPDATE match SET status = 'POSTED', posted_by = '10000000-0000-0000-0000-000000000004', posted_at = NOW()
        WHERE id = '70000000-0000-0000-0000-000000000002';

        INSERT INTO journal_entry (id, entry_number, match_id, invoice_id, supplier_id, posting_date, currency,
                                   total_amount, vat_amount, posted_by, description)
        VALUES ('80000000-0000-0000-0000-000000000002', 'JE-DEMO-2026-002', '70000000-0000-0000-0000-000000000002',
                '60000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', '2026-11-14', 'VND',
                8800000.0000, 800000.0000, '10000000-0000-0000-0000-000000000004', 'Bút toán demo cho hóa đơn 1C26TAA-0000002');

        UPDATE purchase_order SET status = 'PARTIALLY_INVOICED', version = version + 1, updated_at = NOW()
        WHERE id = '40000000-0000-0000-0000-000000000002' AND status = 'OPEN';
    END IF;

    -- Bản seed cũ ghi hạn mức của PO-002 mà không có dòng đối chiếu; tính lại đúng bằng tổng dòng đối chiếu
    UPDATE po_line_capacity c
    SET allocated_qty = s.a, reserved_qty = s.r, allocated_amount = s.a * 200000, reserved_amount = s.r * 200000,
        version = c.version + 1
    FROM (SELECT COALESCE(SUM(matched_qty) FILTER (WHERE allocation_state = 'ALLOCATED'), 0) AS a,
                 COALESCE(SUM(matched_qty) FILTER (WHERE allocation_state = 'RESERVED'), 0) AS r
          FROM match_line WHERE po_line_id = '41000000-0000-0000-0000-000000000002') s
    WHERE c.po_line_id = '41000000-0000-0000-0000-000000000002'
      AND (c.allocated_qty <> s.a OR c.reserved_qty <> s.r);
END $$;

COMMIT;