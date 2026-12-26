-- ============================================================================
-- Enforce core data integrity, SoD, immutability, and allocation constraints
-- at the PostgreSQL layer (NFR-01, NFR-05, NFR-06, FR-16, FR-20, Section 5).
-- ============================================================================

-- 1. NFR-06: audit_logs is strictly append-only (block UPDATE, DELETE, TRUNCATE)
CREATE OR REPLACE FUNCTION fn_audit_logs_immutable()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'audit_logs is append-only; % operation is not allowed', TG_OP
        USING ERRCODE = '23514';
END;
$$;

DROP TRIGGER IF EXISTS trg_audit_logs_block_update_delete ON audit_logs;
CREATE TRIGGER trg_audit_logs_block_update_delete
    BEFORE UPDATE OR DELETE ON audit_logs
    FOR EACH STATEMENT
    EXECUTE FUNCTION fn_audit_logs_immutable();

DROP TRIGGER IF EXISTS trg_audit_logs_block_truncate ON audit_logs;
CREATE TRIGGER trg_audit_logs_block_truncate
    BEFORE TRUNCATE ON audit_logs
    FOR EACH STATEMENT
    EXECUTE FUNCTION fn_audit_logs_immutable();

-- 2. FR-20 / NFR-05 / Section 5: Segregation of Duties & actor trail on match
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_match_sod_approver'
    ) THEN
        ALTER TABLE match
            ADD CONSTRAINT chk_match_sod_approver CHECK (
                approved_by IS NULL OR approved_by <> proposed_by
            );
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_match_sod_poster'
    ) THEN
        ALTER TABLE match
            ADD CONSTRAINT chk_match_sod_poster CHECK (
                posted_by IS NULL OR (
                    posted_by <> proposed_by
                    AND (approved_by IS NULL OR posted_by <> approved_by)
                )
            );
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_match_status_actors'
    ) THEN
        ALTER TABLE match
            ADD CONSTRAINT chk_match_status_actors CHECK (
                (status = 'PROPOSED' AND approved_by IS NULL AND posted_by IS NULL)
                OR (status = 'APPROVED' AND approved_by IS NOT NULL AND posted_by IS NULL)
                OR (status = 'POSTED' AND approved_by IS NOT NULL AND posted_by IS NOT NULL)
                OR (status IN ('REJECTED', 'CANCELLED') AND posted_by IS NULL)
            );
    END IF;
END $$;

-- 3. Section 5: POSTED matches cannot be updated or deleted
CREATE OR REPLACE FUNCTION fn_prevent_posted_match_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF OLD.status = 'POSTED' THEN
        RAISE EXCEPTION 'Match % is POSTED and immutable; % operation is not allowed', OLD.id, TG_OP
            USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_match_immutable_when_posted ON match;
CREATE TRIGGER trg_match_immutable_when_posted
    BEFORE UPDATE OR DELETE ON match
    FOR EACH ROW
    EXECUTE FUNCTION fn_prevent_posted_match_mutation();

-- 4. FR-16: At most one non-rejected/non-cancelled match per invoice
DROP INDEX IF EXISTS uq_match_one_active_per_invoice;
CREATE UNIQUE INDEX uq_match_one_active_per_invoice
    ON match (invoice_id)
    WHERE status IN ('PROPOSED', 'APPROVED', 'POSTED');

-- 5. Clean up legacy unused table/index if still present on clean builds
DROP INDEX IF EXISTS uq_match_exception_open_natural_key;
DROP TABLE IF EXISTS idempotency_keys;

-- 6. NFR-01 / Section 5: Enforce amount allocation capacity at DB level
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_capacity_amount_not_over_committed'
    ) THEN
        ALTER TABLE po_line_capacity
            ADD CONSTRAINT chk_capacity_amount_not_over_committed CHECK (
                allocated_amount + reserved_amount <= ordered_amount
            );
    END IF;
END $$;

-- 7. Section 5: Enforce invoice total = subtotal + vat_amount
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_invoice_total_equals_subtotal_plus_vat'
    ) THEN
        ALTER TABLE invoice
            ADD CONSTRAINT chk_invoice_total_equals_subtotal_plus_vat CHECK (
                total = subtotal + vat_amount
            );
    END IF;
END $$;
