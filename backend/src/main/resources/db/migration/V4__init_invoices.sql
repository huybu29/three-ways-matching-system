-- ============================================================================
-- V4: INVOICES & INVOICE LINES
-- ============================================================================

CREATE TABLE invoice (
    id                UUID           PRIMARY KEY DEFAULT gen_random_uuid(),
    supplier_id       UUID           NOT NULL,
    purchase_order_id UUID           NULL,
    invoice_series    VARCHAR(50)    NOT NULL,
    invoice_number    VARCHAR(50)    NOT NULL,
    issue_date        DATE           NOT NULL,
    currency          VARCHAR(10)    NOT NULL DEFAULT 'VND',
    status            VARCHAR(30)    NOT NULL DEFAULT 'RECEIVED',
    subtotal          NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    vat_amount        NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    total             NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    created_by        UUID           NULL,
    approved_by       UUID           NULL,
    posted_by         UUID           NULL,
    status_reason     VARCHAR(500)   NULL,
    version           BIGINT         NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_invoice_supplier FOREIGN KEY (supplier_id) REFERENCES supplier (id),
    CONSTRAINT fk_invoice_po FOREIGN KEY (purchase_order_id) REFERENCES purchase_order (id),
    CONSTRAINT chk_invoice_amounts CHECK (subtotal >= 0 AND vat_amount >= 0 AND total >= 0)
);

CREATE UNIQUE INDEX uq_invoice_active_natural_key
    ON invoice (supplier_id, invoice_series, invoice_number)
    WHERE status <> 'VOID';

CREATE INDEX idx_invoice_status_created ON invoice (status, created_at DESC);
CREATE INDEX idx_invoice_supplier_date ON invoice (supplier_id, issue_date DESC);

CREATE TABLE invoice_line (
    id          UUID           PRIMARY KEY DEFAULT gen_random_uuid(),
    invoice_id  UUID           NOT NULL,
    po_line_id  UUID           NULL,
    line_no     INT            NOT NULL,
    item_code   VARCHAR(100)   NOT NULL,
    description VARCHAR(500)   NULL,
    qty         NUMERIC(19, 4) NOT NULL,
    matched_qty NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    unit_price  NUMERIC(19, 4) NOT NULL,
    vat_rate    NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_invoice_line_invoice_id_line_no UNIQUE (invoice_id, line_no),
    CONSTRAINT fk_invoice_line_invoice FOREIGN KEY (invoice_id) REFERENCES invoice (id) ON DELETE CASCADE,
    CONSTRAINT fk_invoice_line_po_line FOREIGN KEY (po_line_id) REFERENCES po_line (id),
    CONSTRAINT chk_invoice_line_values CHECK (
        qty > 0 AND matched_qty >= 0 AND unit_price >= 0 AND vat_rate >= 0 AND vat_rate <= 1
    )
);

CREATE INDEX idx_invoice_line_po_line ON invoice_line (po_line_id);