-- =============================================================================
-- BE-5 · Matching · Đồng bộ bảng match / match_line với entity Match / MatchLine
--
-- Vì sao cần: V1_0_5 tạo match_proposals / match_lines với tên và cột khác entity, nên chưa bao giờ
-- được dùng (Hibernate ddl-auto=update tự tạo match / match_line). Hệ quả: partial unique index
-- "một match đang hoạt động mỗi hóa đơn" nằm trên bảng không dùng tới.
-- Không sửa V1_0_5 (đã có trên develop, Flyway sẽ báo lệch checksum); migration này thay thế nó.
--
-- Chạy được cả trên DB mới lẫn DB mà Hibernate đã tạo sẵn match / match_line:
--   CREATE TABLE IF NOT EXISTS + ADD COLUMN IF NOT EXISTS + CHECK ... NOT VALID
--   (NOT VALID: chỉ kiểm dữ liệu ghi mới, không làm hỏng migration vì dữ liệu cũ).
-- Cần PostgreSQL 15+ (NULLS NOT DISTINCT); dự án dùng postgres:16.
-- =============================================================================

-- 1. Bỏ 2 bảng không có entity nào dùng (do V1_0_5 tạo)
DROP TABLE IF EXISTS match_lines;
DROP TABLE IF EXISTS match_proposals;

-- 2. Bảng match (khớp entity Match + BaseEntity)
CREATE TABLE IF NOT EXISTS match (
    id                      UUID          PRIMARY KEY,
    invoice_id              UUID          NOT NULL,
    status                  VARCHAR(30)   NOT NULL,
    source                  VARCHAR(20)   NOT NULL,
    allocation_state        VARCHAR(20)   NOT NULL,
    overall_confidence      NUMERIC(5,4),
    tolerance_policy_id     UUID,
    has_variance_exception  BOOLEAN       NOT NULL DEFAULT FALSE,
    summary_reason          VARCHAR(500),
    proposed_by             UUID          NOT NULL,
    approved_by             UUID,
    approved_at             TIMESTAMPTZ,
    posted_by               UUID,
    posted_at               TIMESTAMPTZ,
    reject_reason           VARCHAR(500),
    version                 BIGINT        NOT NULL DEFAULT 0,
    created_at              TIMESTAMPTZ   NOT NULL,
    updated_at              TIMESTAMPTZ   NOT NULL
);

-- Bảng do Hibernate tạo trước đó: thêm cột mới, nới NOT NULL của overall_confidence (MANUAL = null)
ALTER TABLE match ADD COLUMN IF NOT EXISTS approved_at   TIMESTAMPTZ;
ALTER TABLE match ADD COLUMN IF NOT EXISTS posted_at     TIMESTAMPTZ;
ALTER TABLE match ADD COLUMN IF NOT EXISTS reject_reason VARCHAR(500);
ALTER TABLE match ALTER COLUMN overall_confidence DROP NOT NULL;
UPDATE match SET overall_confidence = NULL WHERE source = 'MANUAL' AND overall_confidence IS NOT NULL;

-- 3. Bảng match_line (khớp entity MatchLine + BaseEntity)
CREATE TABLE IF NOT EXISTS match_line (
    id                   UUID           PRIMARY KEY,
    match_id             UUID           NOT NULL REFERENCES match (id),
    line_no              INTEGER        NOT NULL,
    invoice_line_id      UUID           NOT NULL,
    po_id                UUID           NOT NULL,
    po_line_id           UUID           NOT NULL,
    grn_line_id          UUID,
    match_type           VARCHAR(16)    NOT NULL,
    matched_qty          NUMERIC(19,4)  NOT NULL,
    invoice_unit_price   NUMERIC(19,4)  NOT NULL,
    po_unit_price        NUMERIC(19,4)  NOT NULL,
    matched_amount       NUMERIC(19,4)  NOT NULL,
    reference_qty        NUMERIC(19,4),
    qty_variance         NUMERIC(19,4),
    qty_variance_pct     NUMERIC(19,4),
    price_variance       NUMERIC(19,4),
    price_variance_pct   NUMERIC(19,4),
    amount_variance      NUMERIC(19,4),
    within_tolerance     BOOLEAN,
    confidence_score     NUMERIC(5,4),
    allocation_state     VARCHAR(16)    NOT NULL,
    created_at           TIMESTAMPTZ    NOT NULL,
    updated_at           TIMESTAMPTZ    NOT NULL
);

-- Unique cũ (match, invoice_line, po_line) chặn việc tách 1 dòng hóa đơn theo nhiều GRN của cùng dòng PO
-- (thiết kế be5-one-to-many-allocation-design.md mục 4.5) → thay bằng khóa có grn_line_id.
ALTER TABLE match_line DROP CONSTRAINT IF EXISTS uk_match_line_match_inv_line_po_line;

-- 4. Index
-- Mỗi hóa đơn tối đa 1 Match đang hoạt động; REJECTED/CANCELLED/POSTED không bị giới hạn
CREATE UNIQUE INDEX IF NOT EXISTS uk_match_active_invoice
    ON match (invoice_id) WHERE status IN ('PROPOSED', 'APPROVED');
CREATE INDEX IF NOT EXISTS idx_match_invoice_created ON match (invoice_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_match_status_created  ON match (status, created_at, id);

-- 2 chiều (grn_line_id null) vẫn chỉ được 1 dòng cho mỗi (match, invoice_line, po_line)
CREATE UNIQUE INDEX IF NOT EXISTS uk_match_line_inv_po_grn
    ON match_line (match_id, invoice_line_id, po_line_id, grn_line_id) NULLS NOT DISTINCT;
CREATE INDEX IF NOT EXISTS idx_match_line_match ON match_line (match_id);
CREATE INDEX IF NOT EXISTS idx_match_line_invoice_line ON match_line (invoice_line_id);
-- Trùng tên với @Index của entity MatchLine để Hibernate không tạo thêm bản thứ hai
CREATE INDEX IF NOT EXISTS idx_match_line_po_line_alloc_state  ON match_line (po_line_id, allocation_state);
CREATE INDEX IF NOT EXISTS idx_match_line_grn_line_alloc_state ON match_line (grn_line_id, allocation_state);

-- 5. Check constraint (NOT VALID: không kiểm lại dữ liệu cũ)
DO $$
DECLARE
    c RECORD;
BEGIN
    FOR c IN
        SELECT * FROM (VALUES
            ('match', 'chk_match_status',
             'CHECK (status IN (''PROPOSED'', ''APPROVED'', ''POSTED'', ''REJECTED'', ''CANCELLED''))'),
            ('match', 'chk_match_source',
             'CHECK (source IN (''AUTO'', ''MANUAL''))'),
            ('match', 'chk_match_allocation_state',
             'CHECK (allocation_state IN (''NONE'', ''RESERVED'', ''ALLOCATED'', ''RELEASED''))'),
            ('match', 'chk_match_confidence_by_source',
             'CHECK ((source = ''AUTO'' AND overall_confidence IS NOT NULL AND overall_confidence BETWEEN 0 AND 1)'
             || ' OR (source = ''MANUAL'' AND overall_confidence IS NULL))'),
            ('match', 'chk_match_approved_audit',
             'CHECK (status NOT IN (''APPROVED'', ''POSTED'') OR (approved_by IS NOT NULL AND approved_at IS NOT NULL))'),
            ('match', 'chk_match_posted_audit',
             'CHECK (status <> ''POSTED'' OR (posted_by IS NOT NULL AND posted_at IS NOT NULL))'),
            ('match', 'chk_match_reject_reason',
             'CHECK (status NOT IN (''REJECTED'', ''CANCELLED'') OR reject_reason IS NOT NULL)'),
            ('match_line', 'chk_match_line_match_type',
             'CHECK (match_type IN (''TWO_WAY'', ''THREE_WAY''))'),
            ('match_line', 'chk_match_line_grn_for_three_way',
             'CHECK (match_type = ''TWO_WAY'' OR grn_line_id IS NOT NULL)'),
            ('match_line', 'chk_match_line_qty_positive',
             'CHECK (matched_qty > 0)'),
            ('match_line', 'chk_match_line_price_non_negative',
             'CHECK (invoice_unit_price >= 0 AND po_unit_price >= 0)'),
            ('match_line', 'chk_match_line_allocation_state',
             'CHECK (allocation_state IN (''NONE'', ''RESERVED'', ''ALLOCATED'', ''RELEASED''))')
        ) AS t(tbl, name, def)
    LOOP
        IF NOT EXISTS (
            SELECT 1 FROM pg_constraint
            WHERE conname = c.name AND conrelid = c.tbl::regclass
        ) THEN
            EXECUTE format('ALTER TABLE %I ADD CONSTRAINT %I %s NOT VALID', c.tbl, c.name, c.def);
        END IF;
    END LOOP;
END $$;
