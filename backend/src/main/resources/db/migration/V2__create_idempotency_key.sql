CREATE TABLE idempotency_key (
    key          VARCHAR(128) NOT NULL,
    actor        VARCHAR(100) NOT NULL,
    request_hash VARCHAR(64)  NOT NULL,
    status       VARCHAR(20)  NOT NULL,
    response     JSONB,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),

    CONSTRAINT pk_idempotency_key PRIMARY KEY (key, actor),
    CONSTRAINT chk_idempotency_key_non_blank CHECK (char_length(trim(key)) > 0),
    CONSTRAINT chk_idempotency_status CHECK (status IN ('IN_PROGRESS', 'COMPLETED'))
);

CREATE INDEX idx_idempotency_key_created_at ON idempotency_key (created_at);