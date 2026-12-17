-- ============================================================================
-- V3: PURCHASE ORDER, PO LINE CAPACITY & GOODS RECEIPT
-- ============================================================================

CREATE TABLE purchase_order (
    id           UUID           PRIMARY KEY DEFAULT gen_random_uuid(),
    po_number    VARCHAR(50)    NOT NULL,
    supplier_id  UUID           NOT NULL,
    order_date   DATE           NOT NULL,
    currency     VARCHAR(10)    NOT NULL DEFAULT 'VND',
    total_amount NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    status       VARCHAR(30)    NOT NULL DEFAULT 'OPEN',
    version      BIGINT         NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at   TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_purchase_order_number UNIQUE (po_number),
    CONSTRAINT fk_po_supplier FOREIGN KEY (supplier_id) REFERENCES supplier (id)
);

CREATE INDEX idx_po_supplier_status ON purchase_order (supplier_id, status, created_at DESC);

CREATE TABLE po_line (
    id                UUID           PRIMARY KEY DEFAULT gen_random_uuid(),
    purchase_order_id UUID           NOT NULL,
    line_no           INT            NOT NULL,
    item_code         VARCHAR(100)   NOT NULL,
    description       VARCHAR(500)   NULL,
    ordered_qty       NUMERIC(19, 4) NOT NULL,
    unit_price        NUMERIC(19, 4) NOT NULL,
    vat_rate          NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    created_at        TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_po_line_no UNIQUE (purchase_order_id, line_no),
    CONSTRAINT fk_po_line_po FOREIGN KEY (purchase_order_id) REFERENCES purchase_order (id) ON DELETE CASCADE,
    CONSTRAINT chk_po_line_values CHECK (
        ordered_qty > 0 AND unit_price >= 0 AND vat_rate >= 0 AND vat_rate <= 1
    )
);

CREATE TABLE po_line_capacity (
    po_line_id       UUID           PRIMARY KEY,
    ordered_qty      NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    allocated_qty    NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    reserved_qty     NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    received_qty     NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    ordered_amount   NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    allocated_amount NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    reserved_amount  NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    received_amount  NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    version          BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT fk_capacity_po_line FOREIGN KEY (po_line_id) REFERENCES po_line (id) ON DELETE CASCADE,
    CONSTRAINT chk_capacity_non_negative CHECK (
        ordered_qty > 0
        AND ordered_amount >= 0
        AND allocated_qty >= 0
        AND allocated_amount >= 0
        AND reserved_qty >= 0
        AND reserved_amount >= 0
        AND received_qty >= 0
        AND received_amount >= 0
    ),
    CONSTRAINT chk_capacity_not_over_committed CHECK (
        allocated_qty + reserved_qty <= ordered_qty
    )
);

CREATE TABLE goods_receipt (
    id                UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    grn_number        VARCHAR(50)  NOT NULL,
    purchase_order_id UUID         NOT NULL,
    received_date     DATE         NOT NULL,
    notes             VARCHAR(500) NULL,
    created_by        UUID         NULL,
    version           BIGINT       NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_goods_receipt_number UNIQUE (grn_number),
    CONSTRAINT fk_grn_po FOREIGN KEY (purchase_order_id) REFERENCES purchase_order (id)
);

CREATE INDEX idx_grn_po_id ON goods_receipt (purchase_order_id, received_date DESC);

CREATE TABLE goods_receipt_line (
    id               UUID           PRIMARY KEY DEFAULT gen_random_uuid(),
    goods_receipt_id UUID           NOT NULL,
    po_line_id       UUID           NOT NULL,
    received_qty     NUMERIC(19, 4) NOT NULL,
    notes            VARCHAR(500)   NULL,
    created_at       TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_grn_line_grn FOREIGN KEY (goods_receipt_id) REFERENCES goods_receipt (id) ON DELETE CASCADE,
    CONSTRAINT fk_grn_line_po_line FOREIGN KEY (po_line_id) REFERENCES po_line (id),
    CONSTRAINT chk_grn_line_qty CHECK (received_qty > 0)
);

CREATE INDEX idx_grn_line_po_line ON goods_receipt_line (po_line_id);