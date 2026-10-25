-- =====================================================================
-- RegBridge - Flyway V13: import items corrected from OCR
--
-- Verbatim means the text as printed on the official page. When a document's page is a scan with an OCR text layer,
-- OCR can misread characters (e.g. 111 for III); the reviewer who enters the item corrects them against the page image
-- and says so. The item then records that it was corrected from OCR and who corrected it (the batch's maker), fixed
-- after insert like the rest of the item (import_item_fixed, V7). Only for a document that has OCR pages.
-- Never edit this file once applied; changes go in V14__...
-- =====================================================================

ALTER TABLE import_item
  ADD COLUMN corrected_from_ocr boolean NOT NULL DEFAULT false,
  ADD COLUMN corrected_by uuid REFERENCES app_user(id),
  ADD CONSTRAINT import_item_ocr_correction CHECK (corrected_from_ocr = (corrected_by IS NOT NULL)),
  ADD CONSTRAINT import_item_ocr_correction_text CHECK (NOT corrected_from_ocr OR action <> 'retire');

-- INSERT: a correction from OCR is made by the batch's maker, on a document that has OCR pages
CREATE FUNCTION import_item_ocr_correction() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  b import_batch%ROWTYPE;
BEGIN
  IF NOT NEW.corrected_from_ocr THEN
    RETURN NEW;
  END IF;
  SELECT * INTO b FROM import_batch WHERE id = NEW.batch_id;
  IF NEW.corrected_by IS DISTINCT FROM b.created_by THEN
    RAISE EXCEPTION 'import_item %: a correction from OCR is recorded for the batch''s maker', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM document_page p WHERE p.document_id = b.document_id AND p.text_source = 'ocr_layer') THEN
    RAISE EXCEPTION 'import_item %: the document has no OCR pages to correct', NEW.id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER import_item_ocr_correction BEFORE INSERT ON import_item
  FOR EACH ROW EXECUTE FUNCTION import_item_ocr_correction();
