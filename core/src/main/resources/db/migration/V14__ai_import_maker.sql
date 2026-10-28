-- =====================================================================
-- RegBridge V14: the AI service as maker of import batches (real data b4)
--
-- * import_batch.origin: manual (a reviewer entered it) or ai_suggested (the AI service proposed it from the
--   document's text). ai_suggested <=> created by a service account. Fixed after insert: V7's
--   import_batch_decision_final lets only the decision change.
-- * A service account may be the maker of an ai_suggested batch, never its checker: this replaces V8's
--   import_batch_no_service_user (which refused a service account as maker too) with a reviewer-only check.
--   Cancelling needs reviewer = maker (V7), so a service account can't cancel either: an AI batch is ended by a
--   reviewer's rejection, or by confirmation.
-- * import_item.origin follows its batch's.
-- * import_item.maker_note: the maker's note about the item for the checker (e.g. the AI's "line-end hyphen kept in
--   "com-municated": check against the page"); fixed after insert by V7's import_item_fixed.
-- The service checks all of this first; these are safety nets.
-- =====================================================================

ALTER TABLE import_batch
  ADD COLUMN origin text NOT NULL DEFAULT 'manual' CHECK (origin IN ('manual', 'ai_suggested'));

ALTER TABLE import_item
  ADD COLUMN maker_note text CHECK (maker_note IS NULL OR (nullif(btrim(maker_note), '') IS NOT NULL
                                                           AND length(maker_note) <= 2000));

DROP TRIGGER import_batch_no_service_user ON import_batch;
CREATE TRIGGER import_batch_no_service_reviewer BEFORE INSERT OR UPDATE OF reviewer_id ON import_batch
  FOR EACH ROW EXECUTE FUNCTION no_service_user('reviewer_id');

CREATE FUNCTION import_batch_origin_check() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF (NEW.origin = 'ai_suggested')
     IS DISTINCT FROM EXISTS (SELECT 1 FROM app_user WHERE id = NEW.created_by AND role = 'service') THEN
    RAISE EXCEPTION 'import_batch %: origin ai_suggested if and only if a service account creates it', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER import_batch_origin_check BEFORE INSERT ON import_batch
  FOR EACH ROW EXECUTE FUNCTION import_batch_origin_check();

CREATE FUNCTION import_item_origin_check() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.origin IS DISTINCT FROM (SELECT origin FROM import_batch WHERE id = NEW.batch_id) THEN
    RAISE EXCEPTION 'import_item %: an item has its batch''s origin', NEW.id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER import_item_origin_check BEFORE INSERT ON import_item
  FOR EACH ROW EXECUTE FUNCTION import_item_origin_check();
