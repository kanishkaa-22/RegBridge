-- =====================================================================
-- RegBridge - Flyway V11: the text of every stored document, page by page
--
-- * source_document.text_extraction: what extracting the text gave, decided once at upload:
--     extracted      the pages are in document_page
--     not_permitted  the PDF's own permissions forbid extracting text (honoured; nothing is stored)
--     not_supported  a format without pages to extract (HTML)
--     failed         the file could not be read (damaged, or a password is needed to open it)
--   null for documents stored before V11 (never extracted). page_count: the PDF's page count (1 for plain text),
--   also when extraction is not permitted.
-- * document_page: one row per page, with where its text came from:
--     text_layer  the document's own text (born-digital)
--     ocr_layer   an invisible text layer over a scanned image (OCR: may contain recognition errors)
--     none        no text on that page (e.g. a scanned page without OCR)
--   The text column is called content, so audit_trigger leaves it out of audit rows like the file's own bytes
--   (it can always be extracted again from the stored file).
-- * Pages are written once, with their document, and never changed (append-only: the app's role has no UPDATE);
--   they are deleted only with a synthetic document (900_remove_synthetic.sql), never for real data.
-- Never edit this file once applied; changes go in V12__...
-- =====================================================================

ALTER TABLE source_document
  ADD COLUMN text_extraction text
    CHECK (text_extraction IN ('extracted', 'not_permitted', 'not_supported', 'failed')),
  ADD COLUMN page_count int CHECK (page_count > 0);

CREATE TABLE document_page (
  document_id  uuid NOT NULL REFERENCES source_document(id) ON DELETE CASCADE,
  page_number  int NOT NULL CHECK (page_number > 0),
  text_source  text NOT NULL CHECK (text_source IN ('text_layer', 'ocr_layer', 'none')),
  content      text NOT NULL,
  PRIMARY KEY (document_id, page_number),
  CONSTRAINT document_page_text CHECK ((text_source = 'none') = (content = ''))
);

-- INSERT: only for a document whose text was extracted, and only within its page count
CREATE FUNCTION document_page_check() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  d source_document%ROWTYPE;
BEGIN
  SELECT * INTO d FROM source_document WHERE id = NEW.document_id;
  IF d.text_extraction IS DISTINCT FROM 'extracted' THEN
    RAISE EXCEPTION 'document_page: document % has no extracted text (text_extraction %)', NEW.document_id,
      coalesce(d.text_extraction, 'null') USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.page_number > d.page_count THEN
    RAISE EXCEPTION 'document_page: page % is beyond document %''s % page(s)', NEW.page_number, NEW.document_id,
      d.page_count USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

-- UPDATE never; DELETE only together with a synthetic document (real pages are evidence, like the file)
CREATE FUNCTION document_page_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    IF EXISTS (SELECT 1 FROM source_document WHERE id = OLD.document_id AND NOT is_synthetic) THEN
      RAISE EXCEPTION 'document_page % of document % is real data and cannot be deleted', OLD.page_number,
        OLD.document_id USING ERRCODE = 'check_violation';
    END IF;
    RETURN OLD;
  END IF;
  RAISE EXCEPTION 'document_page % of document % is immutable', OLD.page_number, OLD.document_id
    USING ERRCODE = 'check_violation';
END $$;

CREATE TRIGGER document_page_check BEFORE INSERT ON document_page
  FOR EACH ROW EXECUTE FUNCTION document_page_check();
CREATE TRIGGER document_page_guard BEFORE UPDATE OR DELETE ON document_page
  FOR EACH ROW EXECUTE FUNCTION document_page_guard();
CREATE TRIGGER audit_document_page AFTER INSERT OR UPDATE OR DELETE ON document_page
  FOR EACH ROW EXECUTE FUNCTION audit_trigger('document_id', 'page_number');

-- append-only for the app (guarded: the role may not exist where this runs)
DO $$ BEGIN
  IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'regbridge_app') THEN
    REVOKE UPDATE ON document_page FROM regbridge_app;
  END IF;
END $$;
