-- =====================================================================
-- RegBridge - Flyway V12: the automatic verbatim check of import items
--
-- * import_item.verbatim_status: whether the item's text is in its document's extracted text (VerbatimCheck),
--   decided once when the batch is created (fixed after insert, like the rest of the item: import_item_fixed, V7):
--     found        on page (import_item.page) .. verbatim_page_to
--     not_found    not in the text; verbatim_note says where the closest passage is and where it differs
--     not_checked  the document has no text to compare with (HTML, a PDF that forbids extracting, a scan without OCR)
--   null for retire items and for items created before V12. verbatim_ocr: the page's text is OCR (recognition
--   errors are possible: compare with the page image).
-- * import_item_check: the checking reviewer's sign-off for an item the check could not confirm (not_found or
--   not_checked): they compared it with the page and give a reason. Written only while the batch is pending, never by
--   its creator or a service account, never changed.
-- * A batch is confirmed only when every not_found / not_checked item has a sign-off by the reviewer confirming it.
-- Never edit this file once applied; changes go in V13__...
-- =====================================================================

ALTER TABLE import_item
  ADD COLUMN verbatim_status  text CHECK (verbatim_status IN ('found', 'not_found', 'not_checked')),
  ADD COLUMN verbatim_page_to int CHECK (verbatim_page_to > 0),
  ADD COLUMN verbatim_ocr     boolean,
  ADD COLUMN verbatim_note    text CHECK (char_length(verbatim_note) <= 1000),
  ADD CONSTRAINT import_item_verbatim_retire CHECK (action <> 'retire' OR verbatim_status IS NULL),
  ADD CONSTRAINT import_item_verbatim_pages CHECK (
    verbatim_page_to IS NULL OR (verbatim_status = 'found' AND page IS NOT NULL AND verbatim_page_to >= page));

CREATE TABLE import_item_check (
  item_id       uuid PRIMARY KEY REFERENCES import_item(id) ON DELETE CASCADE,
  reason        text NOT NULL CHECK (nullif(btrim(reason), '') IS NOT NULL AND char_length(reason) <= 2000),
  checked_by    uuid NOT NULL REFERENCES app_user(id),
  checked_at    timestamptz NOT NULL DEFAULT now(),
  is_synthetic  boolean NOT NULL DEFAULT false
);

-- INSERT: only for an item the check could not confirm, while its batch is pending, by someone else than its maker
CREATE FUNCTION import_item_check_insert() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  i import_item%ROWTYPE;
  b import_batch%ROWTYPE;
BEGIN
  SELECT * INTO i FROM import_item WHERE id = NEW.item_id;
  SELECT * INTO b FROM import_batch WHERE id = i.batch_id;
  IF i.verbatim_status IS NULL OR i.verbatim_status = 'found' THEN
    RAISE EXCEPTION 'import_item_check: item % needs no sign-off (verbatim_status %)', NEW.item_id,
      coalesce(i.verbatim_status, 'null') USING ERRCODE = 'check_violation';
  END IF;
  IF b.status <> 'pending' THEN
    RAISE EXCEPTION 'import_item_check: batch % is %; items are signed off only while pending', b.id, b.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.checked_by = b.created_by THEN
    RAISE EXCEPTION 'import_item_check: the maker of batch % cannot sign off its items', b.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM app_user WHERE id = NEW.checked_by AND role = 'service') THEN
    RAISE EXCEPTION 'import_item_check: a service account never signs off an item' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.is_synthetic IS DISTINCT FROM i.is_synthetic THEN
    RAISE EXCEPTION 'import_item_check: sign-off and item must both be synthetic or both real' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

-- UPDATE never; DELETE only with synthetic data (900_remove_synthetic.sql, through the item)
CREATE FUNCTION import_item_check_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' AND OLD.is_synthetic THEN
    RETURN OLD;
  END IF;
  RAISE EXCEPTION 'import_item_check for item % is final', OLD.item_id USING ERRCODE = 'check_violation';
END $$;

CREATE TRIGGER import_item_check_insert BEFORE INSERT ON import_item_check
  FOR EACH ROW EXECUTE FUNCTION import_item_check_insert();
CREATE TRIGGER import_item_check_guard BEFORE UPDATE OR DELETE ON import_item_check
  FOR EACH ROW EXECUTE FUNCTION import_item_check_guard();
CREATE TRIGGER audit_import_item_check AFTER INSERT OR UPDATE OR DELETE ON import_item_check
  FOR EACH ROW EXECUTE FUNCTION audit_trigger('item_id');

-- confirming: every item the check could not confirm carries the confirming reviewer's sign-off
CREATE FUNCTION import_batch_verbatim_signed_off() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  missing text;
BEGIN
  IF NEW.status = 'confirmed' AND OLD.status = 'pending' THEN
    SELECT string_agg(i.section, ', ' ORDER BY i.position) INTO missing
    FROM import_item i
    WHERE i.batch_id = NEW.id AND i.verbatim_status IN ('not_found', 'not_checked')
      AND NOT EXISTS (SELECT 1 FROM import_item_check c WHERE c.item_id = i.id AND c.checked_by = NEW.reviewer_id);
    IF missing IS NOT NULL THEN
      RAISE EXCEPTION 'import_batch %: not confirmed; the verbatim check could not confirm % and the confirming reviewer '
        'has not signed them off', NEW.id, missing USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER import_batch_verbatim_signed_off BEFORE UPDATE ON import_batch
  FOR EACH ROW EXECUTE FUNCTION import_batch_verbatim_signed_off();

-- append-only for the app (guarded: the role may not exist where this runs)
DO $$ BEGIN
  IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'regbridge_app') THEN
    REVOKE UPDATE ON import_item_check FROM regbridge_app;
  END IF;
END $$;
