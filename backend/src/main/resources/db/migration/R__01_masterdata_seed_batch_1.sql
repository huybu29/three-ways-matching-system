
INSERT INTO invoice (id, supplier_id, purchase_order_id, invoice_series, invoice_number, issue_date, currency, status, subtotal, vat_amount, total, version, created_at, updated_at) VALUES
    -- 1. Khớp hoàn toàn
    ('77777777-7777-4777-8777-000000000001','11111111-1111-4111-8111-000000000001','33333333-3333-4333-8333-000000000001','1C26TSD','9000001',DATE '2026-11-06','VND','RECEIVED', 5000000.0000, 500000.0000, 5500000.0000,0,TIMESTAMPTZ '2026-11-06 08:00:00+07',TIMESTAMPTZ '2026-11-06 08:00:00+07'),
    -- 2. Lệch giá +5% (210.000 so với 200.000)
    ('77777777-7777-4777-8777-000000000002','11111111-1111-4111-8111-000000000002','33333333-3333-4333-8333-000000000002','1C26TSD','9000002',DATE '2026-11-06','VND','RECEIVED',10500000.0000,1050000.0000,11550000.0000,0,TIMESTAMPTZ '2026-11-06 08:01:00+07',TIMESTAMPTZ '2026-11-06 08:01:00+07'),
    -- 3. Lệch số lượng +15% (230 so với 200)
    ('77777777-7777-4777-8777-000000000003','11111111-1111-4111-8111-000000000003','33333333-3333-4333-8333-000000000003','1C26TSD','9000003',DATE '2026-11-06','VND','RECEIVED', 2300000.0000, 230000.0000, 2530000.0000,0,TIMESTAMPTZ '2026-11-06 08:02:00+07',TIMESTAMPTZ '2026-11-06 08:02:00+07'),
    -- 4. Thiếu GRN (PO có nhưng chưa nhận hàng)
    ('77777777-7777-4777-8777-000000000004','11111111-1111-4111-8111-000000000004','33333333-3333-4333-8333-000000000004','1C26TSD','9000004',DATE '2026-11-06','VND','RECEIVED',15000000.0000,1500000.0000,16500000.0000,0,TIMESTAMPTZ '2026-11-06 08:03:00+07',TIMESTAMPTZ '2026-11-06 08:03:00+07'),
    -- 5. Sai thuế suất VAT (hóa đơn 10%, PO 8%)
    ('77777777-7777-4777-8777-000000000005','11111111-1111-4111-8111-000000000006','33333333-3333-4333-8333-000000000005','1C26TSD','9000005',DATE '2026-11-06','VND','RECEIVED', 5000000.0000, 500000.0000, 5500000.0000,0,TIMESTAMPTZ '2026-11-06 08:04:00+07',TIMESTAMPTZ '2026-11-06 08:04:00+07')
  ON CONFLICT (id) DO NOTHING;

-- 2. SEED 3 LOẠI CHÍNH SÁCH DUNG SAI (Mặc định, Theo nhà cung cấp, Theo nhóm hàng)
INSERT INTO tolerance_policy (
    id,
    name,
    supplier_id,
    item_category,
    min_amount,
    max_amount,
    qty_tolerance_pct,
    price_tolerance_pct,
    amount_tolerance_abs,
    require_grn,
    is_default,
    is_active,
    version,
    created_at,
    updated_at
)
VALUES
    -- Loại 1: Chính sách mặc định toàn hệ thống (duy nhất 1 bản ghi is_default = TRUE)
    (
        '22222222-2222-4222-8222-000000000001',
        'Chính sách dung sai mặc định toàn hệ thống',
        NULL,
        NULL,
        NULL,
        NULL,
        2.0000,
        1.0000,
        50000.0000,
        TRUE,
        TRUE,
        TRUE,
        0,
        TIMESTAMPTZ '2026-11-01 08:10:00+07',
        TIMESTAMPTZ '2026-11-01 08:10:00+07'
    ),
    -- Loại 2a: Chính sách riêng theo nhà cung cấp (Đối tác chiến lược FPT IS - ngưỡng chặt 0.5%)
    (
        '22222222-2222-4222-8222-000000000002',
        'Chính sách riêng - Hệ thống Thông tin FPT',
        '11111111-1111-4111-8111-000000000001',
        NULL,
        0.0000,
        500000000.0000,
        0.0000,
        0.5000,
        20000.0000,
        TRUE,
        FALSE,
        TRUE,
        0,
        TIMESTAMPTZ '2026-11-01 08:11:00+07',
        TIMESTAMPTZ '2026-11-01 08:11:00+07'
    ),
    -- Loại 2b: Chính sách riêng theo nhà cung cấp dịch vụ vận tải (Gemadept - không bắt buộc GRN)
    (
        '22222222-2222-4222-8222-000000000003',
        'Chính sách dịch vụ logistics - Gemadept',
        '11111111-1111-4111-8111-000000000009',
        NULL,
        NULL,
        NULL,
        0.0000,
        1.5000,
        100000.0000,
        FALSE,
        FALSE,
        TRUE,
        0,
        TIMESTAMPTZ '2026-11-01 08:12:00+07',
        TIMESTAMPTZ '2026-11-01 08:12:00+07'
    ),
    -- Loại 3a: Chính sách theo nhóm hàng thiết bị CNTT (IT_HARDWARE - không lệch số lượng)
    (
        '22222222-2222-4222-8222-000000000004',
        'Chính sách nhóm hàng Thiết bị CNTT',
        NULL,
        'IT_HARDWARE',
        1000000.0000,
        1000000000.0000,
        0.0000,
        1.0000,
        100000.0000,
        TRUE,
        FALSE,
        TRUE,
        0,
        TIMESTAMPTZ '2026-11-01 08:13:00+07',
        TIMESTAMPTZ '2026-11-01 08:13:00+07'
    ),
    -- Loại 3b: Chính sách theo nhóm hàng văn phòng phẩm (OFFICE_SUPPLIES - cho phép lệch 5% số lượng)
    (
        '22222222-2222-4222-8222-000000000005',
        'Chính sách nhóm hàng Văn phòng phẩm',
        NULL,
        'OFFICE_SUPPLIES',
        0.0000,
        50000000.0000,
        5.0000,
        2.0000,
        15000.0000,
        TRUE,
        FALSE,
        TRUE,
        0,
        TIMESTAMPTZ '2026-11-01 08:14:00+07',
        TIMESTAMPTZ '2026-11-01 08:14:00+07'
    )
ON CONFLICT (id) DO NOTHING;