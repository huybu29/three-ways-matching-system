-- ============================================================================
-- V2: MASTER DATA (SUPPLIER & TOLERANCE POLICY)
-- ============================================================================

CREATE TABLE supplier (
    id         UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    code       VARCHAR(50)  NOT NULL,
    name       VARCHAR(255) NOT NULL,
    tax_code   VARCHAR(20)  NOT NULL,
    address    VARCHAR(500) NULL,
    version    INT          NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_supplier_code UNIQUE (code),
    CONSTRAINT uq_supplier_tax_code UNIQUE (tax_code),
    CONSTRAINT chk_supplier_tax_code_format CHECK (tax_code ~ '^[0-9]{10}(-[0-9]{3})?$')
);

CREATE TABLE tolerance_policy (
    id                   UUID           PRIMARY KEY DEFAULT gen_random_uuid(),
    name                 VARCHAR(100)   NOT NULL,
    supplier_id          UUID           NULL,
    item_category        VARCHAR(100)   NULL,
    min_amount           NUMERIC(19, 4) NULL,
    max_amount           NUMERIC(19, 4) NULL,
    qty_tolerance_pct    NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    price_tolerance_pct  NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    amount_tolerance_abs NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
    require_grn          BOOLEAN        NOT NULL DEFAULT TRUE,
    is_default           BOOLEAN        NOT NULL DEFAULT FALSE,
    is_active            BOOLEAN        NOT NULL DEFAULT TRUE,
    version              INT            NOT NULL DEFAULT 0,
    created_at           TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at           TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_policy_supplier FOREIGN KEY (supplier_id) REFERENCES supplier (id),
    CONSTRAINT chk_policy_pct_range CHECK (
        qty_tolerance_pct >= 0 AND qty_tolerance_pct <= 100
        AND price_tolerance_pct >= 0 AND price_tolerance_pct <= 100
        AND amount_tolerance_abs >= 0
    ),
    CONSTRAINT chk_policy_amount_bounds CHECK (
        min_amount IS NULL OR max_amount IS NULL OR min_amount <= max_amount
    )
);

CREATE UNIQUE INDEX uq_tolerance_policy_single_active_default
    ON tolerance_policy (is_default)
    WHERE is_default = TRUE AND is_active = TRUE;

CREATE INDEX idx_tolerance_policy_lookup
    ON tolerance_policy (is_active, supplier_id, item_category);