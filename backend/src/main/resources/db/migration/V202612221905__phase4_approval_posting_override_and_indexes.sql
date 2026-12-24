-- 1. BE-4: Thêm posted_at cho invoice để phục vụ báo cáo thuế GTGT đầu vào
ALTER TABLE invoice
    ADD COLUMN IF NOT EXISTS posted_at TIMESTAMPTZ NULL;

-- Partial index cho truy vấn báo cáo VAT trên hóa đơn đã hạch toán
CREATE INDEX IF NOT EXISTS idx_invoice_posted_vat
    ON invoice (posted_at, supplier_id)
    WHERE status = 'POSTED' AND posted_at IS NOT NULL;

-- 2. BE-6: Ghi thời điểm duyệt và hạch toán trên bảng match
ALTER TABLE match
    ADD COLUMN IF NOT EXISTS approved_at TIMESTAMPTZ NULL,
    ADD COLUMN IF NOT EXISTS posted_at   TIMESTAMPTZ NULL;

-- 3. BE-2: Lưu thông tin OVERRIDE_TOLERANCE ngay trên match_line (không sửa tolerance_policy gốc)
ALTER TABLE match_line
    ADD COLUMN IF NOT EXISTS tolerance_overridden      BOOLEAN      NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS tolerance_override_by     UUID         NULL,
    ADD COLUMN IF NOT EXISTS tolerance_override_at     TIMESTAMPTZ  NULL,
    ADD COLUMN IF NOT EXISTS tolerance_override_reason VARCHAR(500) NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_match_line_override_fields'
    ) THEN
        ALTER TABLE match_line
            ADD CONSTRAINT chk_match_line_override_fields CHECK (
                NOT tolerance_overridden
                OR (
                    tolerance_override_by IS NOT NULL
                    AND tolerance_override_at IS NOT NULL
                    AND tolerance_override_reason IS NOT NULL
                )
            );
    END IF;
END $$;

-- 4. BE-7: Bổ sung index cho audit_logs (V1 đã có entity_occurred và actor_occurred)
CREATE INDEX IF NOT EXISTS idx_audit_logs_occurred_at
    ON audit_logs (occurred_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_audit_logs_action_occurred
    ON audit_logs (action, occurred_at DESC);