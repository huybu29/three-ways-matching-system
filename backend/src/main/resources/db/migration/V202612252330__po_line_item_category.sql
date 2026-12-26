-- FR-05: nhóm hàng trên dòng PO, dùng để chọn chính sách dung sai theo nhóm hàng.
-- Cho phép NULL: PO cũ và dòng không phân nhóm tiếp tục dùng chính sách theo NCC hoặc mặc định.
ALTER TABLE po_line
    ADD COLUMN IF NOT EXISTS item_category VARCHAR(100) NULL;
