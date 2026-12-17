-- ============================================================================
-- V1: IDENTITY, IDEMPOTENCY & AUDIT LOGS
-- ============================================================================

CREATE TABLE app_user (
    id            UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    username      VARCHAR(50)  NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_app_user_username UNIQUE (username)
);

CREATE TABLE user_role (
    user_id UUID        NOT NULL,
    role    VARCHAR(30) NOT NULL,
    PRIMARY KEY (user_id, role),
    CONSTRAINT fk_user_role_user FOREIGN KEY (user_id) REFERENCES app_user (id) ON DELETE CASCADE
);

-- Bảng JDBC dùng bởi IdempotencyStore
CREATE TABLE idempotency_key (
    key          VARCHAR(128) NOT NULL,
    actor        VARCHAR(128) NOT NULL,
    request_hash VARCHAR(64)  NOT NULL,
    status       VARCHAR(20)  NOT NULL,
    response     TEXT         NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    expires_at   TIMESTAMPTZ  NULL,
    PRIMARY KEY (key, actor)
);

CREATE INDEX idx_idempotency_key_created_at ON idempotency_key (created_at);

-- Bảng JPA entity IdempotencyKeyRecord
CREATE TABLE idempotency_keys (
    id              BIGSERIAL    PRIMARY KEY,
    idempotency_key VARCHAR(128) NOT NULL,
    http_method     VARCHAR(16)  NOT NULL,
    request_path    VARCHAR(255) NOT NULL,
    status          VARCHAR(24)  NOT NULL,
    response_status INT          NULL,
    response_body   TEXT         NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    expires_at      TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_idempotency_keys_key UNIQUE (idempotency_key)
);

CREATE INDEX idx_idempotency_keys_expires_at ON idempotency_keys (expires_at);

-- Bảng JPA entity AuditLog
CREATE TABLE audit_logs (
    id          BIGSERIAL    PRIMARY KEY,
    occurred_at TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    actor_id    UUID         NULL,
    actor_roles JSONB        NOT NULL DEFAULT '[]'::jsonb,
    action      VARCHAR(255) NOT NULL,
    entity_type VARCHAR(255) NOT NULL,
    entity_id   UUID         NOT NULL,
    before_data JSONB        NULL,
    after_data  JSONB        NULL,
    request_id  VARCHAR(255) NULL,
    ip_address  VARCHAR(255) NULL
);

CREATE INDEX idx_audit_logs_entity_occurred ON audit_logs (entity_type, entity_id, occurred_at DESC);
CREATE INDEX idx_audit_logs_actor_occurred ON audit_logs (actor_id, occurred_at DESC);