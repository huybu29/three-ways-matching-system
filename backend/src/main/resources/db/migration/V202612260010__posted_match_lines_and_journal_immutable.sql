-- ============================================================================
-- Mục 5 / NFR-05: đối chiếu đã hạch toán là bất biến, kể cả các dòng và bút toán của nó.
-- V202612251425 mới khóa bảng match; migration này khóa nốt match_line và journal_entry.
-- ============================================================================

-- 1. Dòng đối chiếu: không thêm, sửa, xóa khi đối chiếu đã POSTED
CREATE OR REPLACE FUNCTION fn_prevent_posted_match_line_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_match_id UUID := CASE WHEN TG_OP = 'INSERT' THEN NEW.match_id ELSE OLD.match_id END;
BEGIN
    IF EXISTS (SELECT 1 FROM match m WHERE m.id = v_match_id AND m.status = 'POSTED')
       OR (TG_OP = 'UPDATE' AND NEW.match_id <> OLD.match_id) THEN
        RAISE EXCEPTION 'match_line of match % is immutable; % operation is not allowed', v_match_id, TG_OP
            USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_match_line_immutable_when_posted ON match_line;
CREATE TRIGGER trg_match_line_immutable_when_posted
    BEFORE INSERT OR UPDATE OR DELETE ON match_line
    FOR EACH ROW
    EXECUTE FUNCTION fn_prevent_posted_match_line_mutation();

-- 2. Bút toán: không sửa, không xóa. Ngoại lệ duy nhất là gắn mã lệnh thanh toán một lần (JournalEntry.attachPaymentInstruction)
CREATE OR REPLACE FUNCTION fn_prevent_journal_entry_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'UPDATE'
       AND OLD.payment_instruction_id IS NULL
       AND (to_jsonb(NEW) - ARRAY['payment_instruction_id', 'version', 'updated_at'])
         = (to_jsonb(OLD) - ARRAY['payment_instruction_id', 'version', 'updated_at']) THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'journal_entry % is immutable; % operation is not allowed', OLD.id, TG_OP
        USING ERRCODE = '23514';
END;
$$;

DROP TRIGGER IF EXISTS trg_journal_entry_immutable ON journal_entry;
CREATE TRIGGER trg_journal_entry_immutable
    BEFORE UPDATE OR DELETE ON journal_entry
    FOR EACH ROW
    EXECUTE FUNCTION fn_prevent_journal_entry_mutation();

-- 3. TRUNCATE không kích hoạt trigger theo dòng nên phải chặn riêng
CREATE OR REPLACE FUNCTION fn_prevent_ledger_truncate()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'TRUNCATE is not allowed on %', TG_TABLE_NAME
        USING ERRCODE = '23514';
END;
$$;

DROP TRIGGER IF EXISTS trg_match_block_truncate ON match;
CREATE TRIGGER trg_match_block_truncate
    BEFORE TRUNCATE ON match FOR EACH STATEMENT EXECUTE FUNCTION fn_prevent_ledger_truncate();

DROP TRIGGER IF EXISTS trg_match_line_block_truncate ON match_line;
CREATE TRIGGER trg_match_line_block_truncate
    BEFORE TRUNCATE ON match_line FOR EACH STATEMENT EXECUTE FUNCTION fn_prevent_ledger_truncate();

DROP TRIGGER IF EXISTS trg_journal_entry_block_truncate ON journal_entry;
CREATE TRIGGER trg_journal_entry_block_truncate
    BEFORE TRUNCATE ON journal_entry FOR EACH STATEMENT EXECUTE FUNCTION fn_prevent_ledger_truncate();
