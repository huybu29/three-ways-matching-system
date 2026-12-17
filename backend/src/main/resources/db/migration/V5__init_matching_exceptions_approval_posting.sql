-- ============================================================================
-- V5: MATCHING ENGINE, MATCH EXCEPTIONS & JOURNAL ENTRY POSTING
-- ============================================================================

CREATE TABLE match (
    id                     UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    invoice_id             UUID          NOT NULL,
    status                 VARCHAR(30)   NOT NULL DEFAULT 'PROPOSED',
    source                 VARCHAR(20)   NOT NULL DEFAULT 'AUTO',
    allocation_state       VARCHAR(20)   NOT NULL DEFAULT 'NONE',
    overall_confidence     NUMERIC(5, 4) NOT NULL DEFAULT 0.0000,
    tolerance_policy_id    UUID          NULL,
    has_variance_exception BOOLEAN       NOT NULL DEFAULT FALSE,
    summary_reason         VARCHAR(500)  NULL,
    proposed_by            UUID          NOT NULL,
    approved_by            UUID          NULL,
    posted_by              UUID          NULL,
    version                BIGINT        NOT NULL DEFAULT 0,
    created_at             TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at             TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_match_invoice FOREIGN KEY (invoice_id) REFERENCES invoice (id),
    CONSTRAINT fk_match_policy FOREIGN KEY (tolerance_policy_id) REFERENCES tolerance_policy (id)
);

CREATE INDEX idx_match_invoice_status ON match (invoice_id, status);

CREATE TABLE match_line (
    id                 UUID           PRIMARY KEY DEFAULT gen_random_uuid(),
    match_id           UUID           NOT NULL,
    line_no            INT            NOT NULL,
    invoice_line_id    UUID           NOT NULL,
    po_id              UUID           NOT NULL,
    po_line_id         UUID           NOT NULL,
    grn_line_id        UUID           NULL,
    match_type         VARCHAR(16)    NOT NULL,
    matched_qty        NUMERIC(19, 4) NOT NULL,
    invoice_unit_price NUMERIC(19, 4) NOT NULL,
    po_unit_price      NUMERIC(19, 4) NOT NULL,
    matched_amount     NUMERIC(19, 4) NOT NULL,
    reference_qty      NUMERIC(19, 4) NULL,
    qty_variance       NUMERIC(19, 4) NULL,
    qty_variance_pct   NUMERIC(19, 4) NULL,
    price_variance     NUMERIC(19, 4) NULL,
    price_variance_pct NUMERIC(19, 4) NULL,
    amount_variance    NUMERIC(19, 4) NULL,
    within_tolerance   BOOLEAN        NULL,
    confidence_score   NUMERIC(5, 4)  NULL,
    allocation_state   VARCHAR(16)    NOT NULL,
    created_at         TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at         TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_match_line_match FOREIGN KEY (match_id) REFERENCES match (id) ON DELETE CASCADE,
    CONSTRAINT fk_match_line_invoice_line FOREIGN KEY (invoice_line_id) REFERENCES invoice_line (id),
    CONSTRAINT fk_match_line_po FOREIGN KEY (po_id) REFERENCES purchase_order (id),
    CONSTRAINT fk_match_line_po_line FOREIGN KEY (po_line_id) REFERENCES po_line (id),
    CONSTRAINT fk_match_line_grn_line FOREIGN KEY (grn_line_id) REFERENCES goods_receipt_line (id)
);

CREATE INDEX idx_match_line_match_id ON match_line (match_id);

CREATE TABLE match_exception (
    id              UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    invoice_id      UUID          NOT NULL,
    invoice_line_id UUID          NULL,
    po_line_id      UUID          NULL,
    match_id        UUID          NULL,
    exception_type  VARCHAR(40)   NOT NULL,
    status          VARCHAR(20)   NOT NULL DEFAULT 'OPEN',
    message         VARCHAR(1000) NOT NULL,
    details         JSONB         NULL,
    resolved_by     UUID          NULL,
    resolved_at     TIMESTAMPTZ   NULL,
    resolution_note VARCHAR(1000) NULL,
    version         BIGINT        NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX uq_match_exception_open_dedup
    ON match_exception (
        invoice_id,
        COALESCE(invoice_line_id, '00000000-0000-0000-0000-000000000000'::uuid),
        COALESCE(po_line_id, '00000000-0000-0000-0000-000000000000'::uuid),
        exception_type
    )
    WHERE status = 'OPEN';

CREATE INDEX idx_match_exception_invoice_status ON match_exception (invoice_id, status);

CREATE TABLE journal_entry (
    id                     UUID           PRIMARY KEY DEFAULT gen_random_uuid(),
    entry_number           VARCHAR(50)    NOT NULL,
    match_id               UUID           NOT NULL,
    invoice_id             UUID           NOT NULL,
    supplier_id            UUID           NOT NULL,
    payment_instruction_id UUID           NULL,
    posting_date           DATE           NOT NULL,
    currency               VARCHAR(10)    NOT NULL,
    total_amount           NUMERIC(19, 4) NOT NULL,
    vat_amount             NUMERIC(19, 4) NOT NULL,
    posted_by              UUID           NOT NULL,
    posted_at              TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    description            VARCHAR(500)   NULL,
    version                BIGINT         NOT NULL DEFAULT 0,
    created_at             TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at             TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_journal_entry_match_id UNIQUE (match_id),
    CONSTRAINT uk_journal_entry_entry_number UNIQUE (entry_number),
    CONSTRAINT fk_journal_entry_match FOREIGN KEY (match_id) REFERENCES match (id),
    CONSTRAINT fk_journal_entry_invoice FOREIGN KEY (invoice_id) REFERENCES invoice (id),
    CONSTRAINT fk_journal_entry_supplier FOREIGN KEY (supplier_id) REFERENCES supplier (id),
    CONSTRAINT chk_journal_entry_total CHECK (total_amount > 0 AND vat_amount >= 0)
);