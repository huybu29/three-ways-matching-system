ALTER TABLE invoice
    ADD COLUMN IF NOT EXISTS supplier_tax_code VARCHAR(30) NULL;

UPDATE invoice i
SET supplier_tax_code = s.tax_code
FROM supplier s
WHERE i.supplier_id = s.id
  AND i.supplier_tax_code IS NULL;