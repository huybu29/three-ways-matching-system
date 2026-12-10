CREATE INDEX IF NOT EXISTS idx_match_exception_open_created_id
    ON match_exception (created_at DESC, id DESC)
    WHERE status = 'OPEN';