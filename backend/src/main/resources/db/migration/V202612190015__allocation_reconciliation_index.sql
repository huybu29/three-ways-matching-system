CREATE INDEX IF NOT EXISTS idx_match_line_po_line_alloc_state
    ON match_line (po_line_id, allocation_state)
    WHERE allocation_state IN ('RESERVED', 'ALLOCATED');