-- =====================================================================
-- RegBridge — Flyway V3: manual mappings and maker-checker
-- * note: the creator's note on a manual mapping (separate from comment,
--   which is the reviewer's decision comment / rejection reason)
-- * maker-checker: nobody approves or rejects a mapping they created
-- * a manual mapping must name its creator (so maker-checker can't be bypassed)
-- The service checks all of this first (403 / 400); these are safety nets.
-- Checked before writing: 0 existing rows in the seed or regbridge_dev violate them.
-- =====================================================================

ALTER TABLE mapping ADD COLUMN note text;

ALTER TABLE mapping ADD CONSTRAINT mapping_maker_checker
  CHECK (reviewer_id IS NULL OR created_by IS NULL OR reviewer_id <> created_by);

ALTER TABLE mapping ADD CONSTRAINT mapping_manual_has_creator
  CHECK (origin <> 'manual' OR created_by IS NOT NULL);

-- The creator's note is evidence too: fixed after insert.
CREATE FUNCTION mapping_note_fixed() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.note IS DISTINCT FROM OLD.note THEN
    RAISE EXCEPTION 'mapping %: note cannot be changed after insert', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER mapping_note_fixed BEFORE UPDATE OF note ON mapping
  FOR EACH ROW EXECUTE FUNCTION mapping_note_fixed();
