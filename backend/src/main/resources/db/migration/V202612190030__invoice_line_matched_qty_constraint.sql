ALTER TABLE invoice_line
    ADD CONSTRAINT chk_invoice_line_matched_le_qty CHECK (matched_qty <= qty);