-- =====================================================================
-- RegBridge — Flyway V7: regulation import (staged, maker-checker)
-- * source_document: the uploaded file itself (bytea), its SHA-256 verified by the database; immutable.
--   Which kind of data a database holds is a database setting, set once by the owner outside migrations:
--     ALTER DATABASE regbridge     SET regbridge.data_kind = 'real';
--     ALTER DATABASE regbridge_dev SET regbridge.data_kind = 'synthetic';
--   Not set (test containers, a fresh database) = synthetic only.
-- * import_batch + import_item: a pending import of one document into one regulation (new, or a new
--   version of an existing one). Nothing outside these tables changes until a second reviewer confirms;
--   only then are the regulation (if new), the source_snapshot and the requirement rows written.
-- * requirement.import_batch_id and source_snapshot.document_id link the result to its import.
-- * audit_trigger: the file content is left out of audit rows (the hash and size prove what was stored).
-- The service checks everything first; these are safety nets. Audited like every table.
-- =====================================================================

CREATE TYPE import_status      AS ENUM ('pending', 'confirmed', 'rejected', 'cancelled');
CREATE TYPE import_item_action AS ENUM ('new', 'changed', 'unchanged', 'retire');

-- ---------------------------------------------------------------------
-- source_document
-- ---------------------------------------------------------------------
CREATE TABLE source_document (
  id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  sha256        text NOT NULL UNIQUE CHECK (sha256 ~ '^[0-9a-f]{64}$'),
  content       bytea NOT NULL,
  size_bytes    int NOT NULL,
  content_type  text NOT NULL CHECK (content_type IN ('application/pdf', 'text/html', 'text/plain')),
  file_name     text,
  source_url    text NOT NULL CHECK (source_url ~ '^https?://'),
  retrieved_at  timestamptz NOT NULL,
  uploaded_by   uuid NOT NULL REFERENCES app_user(id),
  is_synthetic  boolean NOT NULL DEFAULT false,
  created_at    timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT source_document_size CHECK (size_bytes = octet_length(content) AND size_bytes BETWEEN 1 AND 20971520),
  -- the database verifies the hash: it can never disagree with the stored bytes
  CONSTRAINT source_document_hash CHECK (sha256 = encode(sha256(content), 'hex'))
);

-- INSERT: the database's data kind decides what may be stored; a synthetic user never uploads real data
CREATE FUNCTION source_document_check() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  kind text := nullif(current_setting('regbridge.data_kind', true), '');
BEGIN
  IF kind IS NOT NULL AND kind NOT IN ('real', 'synthetic') THEN
    RAISE EXCEPTION 'regbridge.data_kind must be real or synthetic; got %', kind USING ERRCODE = 'check_violation';
  END IF;
  IF kind = 'real' AND NEW.is_synthetic THEN
    RAISE EXCEPTION 'source_document %: this database holds real data only', NEW.id USING ERRCODE = 'check_violation';
  END IF;
  IF coalesce(kind, 'synthetic') = 'synthetic' AND NOT NEW.is_synthetic THEN
    RAISE EXCEPTION 'source_document %: this database holds synthetic data only (regbridge.data_kind is not real)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT NEW.is_synthetic AND EXISTS (SELECT 1 FROM app_user WHERE id = NEW.uploaded_by AND is_synthetic) THEN
    RAISE EXCEPTION 'source_document %: a real document cannot be uploaded by a synthetic user', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

-- UPDATE never; DELETE only synthetic (real documents are evidence)
CREATE FUNCTION source_document_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    IF NOT OLD.is_synthetic THEN
      RAISE EXCEPTION 'source_document % is real data and cannot be deleted', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN OLD;
  END IF;
  RAISE EXCEPTION 'source_document % is immutable', OLD.id USING ERRCODE = 'check_violation';
END $$;

CREATE TRIGGER source_document_check BEFORE INSERT ON source_document
  FOR EACH ROW EXECUTE FUNCTION source_document_check();
CREATE TRIGGER source_document_guard BEFORE UPDATE OR DELETE ON source_document
  FOR EACH ROW EXECUTE FUNCTION source_document_guard();

-- ---------------------------------------------------------------------
-- import_batch: either an existing regulation (a new version) or complete metadata for a new one
-- ---------------------------------------------------------------------
CREATE TABLE import_batch (
  id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  document_id         uuid NOT NULL REFERENCES source_document(id) ON DELETE RESTRICT,
  is_new_regulation   boolean NOT NULL,
  regulation_id       uuid REFERENCES regulation(id) ON DELETE RESTRICT,  -- new: set at confirmation
  new_regulator_id    uuid REFERENCES regulator(id) ON DELETE RESTRICT,
  new_citation        text,
  new_title           text,
  new_doc_type        text,
  new_published_date  date,
  new_effective_date  date,
  new_url             text,
  status              import_status NOT NULL DEFAULT 'pending',
  created_by          uuid NOT NULL REFERENCES app_user(id),
  reviewer_id         uuid REFERENCES app_user(id),
  reviewed_at         timestamptz,
  review_comment      text,
  snapshot_id         uuid REFERENCES source_snapshot(id) ON DELETE RESTRICT,   -- set at confirmation
  is_synthetic        boolean NOT NULL DEFAULT false,
  created_at          timestamptz NOT NULL DEFAULT now(),
  updated_at          timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT import_batch_target CHECK (
    CASE WHEN is_new_regulation
         THEN new_regulator_id IS NOT NULL AND nullif(btrim(new_citation), '') IS NOT NULL
              AND nullif(btrim(new_title), '') IS NOT NULL AND new_url ~ '^https?://'
              AND (regulation_id IS NULL OR status = 'confirmed')
         ELSE regulation_id IS NOT NULL AND new_regulator_id IS NULL AND new_citation IS NULL
              AND new_title IS NULL AND new_doc_type IS NULL AND new_published_date IS NULL
              AND new_effective_date IS NULL AND new_url IS NULL END),
  CONSTRAINT import_batch_confirmed CHECK (status <> 'confirmed' OR (regulation_id IS NOT NULL AND snapshot_id IS NOT NULL)),
  CONSTRAINT import_batch_decided_by CHECK (status = 'pending' OR (reviewer_id IS NOT NULL AND reviewed_at IS NOT NULL)),
  CONSTRAINT import_batch_rejection_comment CHECK (status <> 'rejected' OR nullif(btrim(review_comment), '') IS NOT NULL),
  -- maker-checker: the maker never confirms or rejects; cancelling is the maker's own act
  CONSTRAINT import_batch_maker_checker CHECK (status NOT IN ('confirmed', 'rejected') OR reviewer_id <> created_by),
  CONSTRAINT import_batch_cancel_by_maker CHECK (status <> 'cancelled' OR reviewer_id = created_by)
);
CREATE INDEX import_batch_document_idx ON import_batch (document_id);
-- one pending batch per regulation, and per new citation
CREATE UNIQUE INDEX import_one_pending_per_regulation
  ON import_batch (regulation_id) WHERE status = 'pending' AND NOT is_new_regulation;
CREATE UNIQUE INDEX import_one_pending_per_new_citation
  ON import_batch (new_regulator_id, lower(btrim(new_citation))) WHERE status = 'pending' AND is_new_regulation;
-- a document is imported (confirmed) at most once
CREATE UNIQUE INDEX import_document_confirmed_once ON import_batch (document_id) WHERE status = 'confirmed';

-- INSERT: synthetic consistency with the document and the regulation / regulator
CREATE FUNCTION import_batch_check() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF (SELECT is_synthetic FROM source_document WHERE id = NEW.document_id) IS DISTINCT FROM NEW.is_synthetic
     OR (NEW.regulation_id IS NOT NULL
         AND (SELECT is_synthetic FROM regulation WHERE id = NEW.regulation_id) IS DISTINCT FROM NEW.is_synthetic)
     OR (NEW.new_regulator_id IS NOT NULL
         AND (SELECT is_synthetic FROM regulator WHERE id = NEW.new_regulator_id) IS DISTINCT FROM NEW.is_synthetic) THEN
    RAISE EXCEPTION 'import_batch %: document, regulation and batch must all be synthetic or all real', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT NEW.is_synthetic AND EXISTS (SELECT 1 FROM app_user WHERE id = NEW.created_by AND is_synthetic) THEN
    RAISE EXCEPTION 'import_batch %: a real import cannot be created by a synthetic user', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status <> 'pending' THEN
    RAISE EXCEPTION 'import_batch %: a batch starts pending', NEW.id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

-- UPDATE: only the decision (and, at confirmation, the regulation and snapshot it produced), only while pending
CREATE FUNCTION import_batch_decision_final() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF (to_jsonb(NEW) - 'status' - 'reviewer_id' - 'reviewed_at' - 'review_comment' - 'snapshot_id' - 'regulation_id' - 'updated_at')
     IS DISTINCT FROM
     (to_jsonb(OLD) - 'status' - 'reviewer_id' - 'reviewed_at' - 'review_comment' - 'snapshot_id' - 'regulation_id' - 'updated_at') THEN
    RAISE EXCEPTION 'import_batch %: only the decision can change', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF NOT OLD.is_new_regulation AND NEW.regulation_id IS DISTINCT FROM OLD.regulation_id THEN
    RAISE EXCEPTION 'import_batch %: the target regulation cannot change', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'pending' AND (to_jsonb(NEW) - 'updated_at') IS DISTINCT FROM (to_jsonb(OLD) - 'updated_at') THEN
    RAISE EXCEPTION 'import_batch % is already % and its decision is final', OLD.id, OLD.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER import_batch_check          BEFORE INSERT ON import_batch FOR EACH ROW EXECUTE FUNCTION import_batch_check();
CREATE TRIGGER import_batch_decision_final BEFORE UPDATE ON import_batch FOR EACH ROW EXECUTE FUNCTION import_batch_decision_final();
CREATE TRIGGER import_batch_updated_at     BEFORE UPDATE ON import_batch FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------
-- import_item: one section of the document, classified against the regulation's current requirements
-- ---------------------------------------------------------------------
CREATE TABLE import_item (
  id                      uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  batch_id                uuid NOT NULL REFERENCES import_batch(id) ON DELETE RESTRICT,
  position                int NOT NULL CHECK (position > 0),
  section                 text NOT NULL CHECK (nullif(btrim(section), '') IS NOT NULL),
  section_key             text GENERATED ALWAYS AS (lower(regexp_replace(btrim(section), '\s+', ' ', 'g'))) STORED,
  verbatim_text           text,                                    -- exactly as supplied (null for retire)
  page                    int CHECK (page > 0),
  action                  import_item_action NOT NULL,
  matched_requirement_id  uuid REFERENCES requirement(id) ON DELETE RESTRICT,  -- current at batch time
  created_requirement_id  uuid REFERENCES requirement(id) ON DELETE RESTRICT,  -- set once at confirmation
  origin                  text NOT NULL DEFAULT 'manual' CHECK (origin IN ('manual', 'ai_suggested')),
  confidence              numeric(4,3) CHECK (confidence BETWEEN 0 AND 1),
  is_synthetic            boolean NOT NULL DEFAULT false,
  UNIQUE (batch_id, section_key),
  UNIQUE (batch_id, position),
  CONSTRAINT import_item_match CHECK ((action = 'new') = (matched_requirement_id IS NULL)),
  CONSTRAINT import_item_text CHECK (CASE WHEN action = 'retire' THEN verbatim_text IS NULL
                                          ELSE nullif(btrim(verbatim_text), '') IS NOT NULL END),
  CONSTRAINT import_item_created CHECK (created_requirement_id IS NULL OR action IN ('new', 'changed'))
);
CREATE UNIQUE INDEX import_item_matched_once ON import_item (batch_id, matched_requirement_id)
  WHERE matched_requirement_id IS NOT NULL;

CREATE FUNCTION import_item_check() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  b import_batch;
BEGIN
  SELECT * INTO b FROM import_batch WHERE id = NEW.batch_id;
  IF b.status <> 'pending' THEN
    RAISE EXCEPTION 'import_item %: batch % is %; items are added only while pending', NEW.id, b.id, b.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF b.is_synthetic IS DISTINCT FROM NEW.is_synthetic THEN
    RAISE EXCEPTION 'import_item %: item and batch must both be synthetic or both real', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.matched_requirement_id IS NOT NULL AND (b.is_new_regulation OR NOT EXISTS (
       SELECT 1 FROM requirement WHERE id = NEW.matched_requirement_id AND regulation_id = b.regulation_id)) THEN
    RAISE EXCEPTION 'import_item %: the matched requirement must belong to the batch''s regulation', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.created_requirement_id IS NOT NULL THEN
    RAISE EXCEPTION 'import_item %: created_requirement_id is set at confirmation', NEW.id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

-- UPDATE: only created_requirement_id, from null to a value, once
CREATE FUNCTION import_item_fixed() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF (to_jsonb(NEW) - 'created_requirement_id' - 'section_key') IS DISTINCT FROM (to_jsonb(OLD) - 'created_requirement_id' - 'section_key')
     OR OLD.created_requirement_id IS NOT NULL THEN
    RAISE EXCEPTION 'import_item % is fixed after insert (only the created requirement is recorded once)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER import_item_check BEFORE INSERT ON import_item FOR EACH ROW EXECUTE FUNCTION import_item_check();
CREATE TRIGGER import_item_fixed BEFORE UPDATE ON import_item FOR EACH ROW EXECUTE FUNCTION import_item_fixed();

-- ---------------------------------------------------------------------
-- links to the import (requirement_guard compares whole rows, so import_batch_id is fixed after insert)
-- ---------------------------------------------------------------------
ALTER TABLE requirement     ADD COLUMN import_batch_id uuid REFERENCES import_batch(id) ON DELETE RESTRICT;
ALTER TABLE source_snapshot ADD COLUMN document_id     uuid REFERENCES source_document(id) ON DELETE RESTRICT;
CREATE INDEX requirement_import_batch_idx ON requirement (import_batch_id) WHERE import_batch_id IS NOT NULL;

-- ---------------------------------------------------------------------
-- audit: as V1, but the file content is never copied into audit_log (the hash and size are)
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION audit_trigger() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  v_actor uuid  := nullif(current_setting('app.user_id', true), '')::uuid;
  v_old   jsonb := CASE WHEN TG_OP <> 'INSERT' THEN to_jsonb(OLD) - 'search_tsv' - 'content' END;
  v_new   jsonb := CASE WHEN TG_OP <> 'DELETE' THEN to_jsonb(NEW) - 'search_tsv' - 'content' END;
  v_row   jsonb := coalesce(v_new, v_old);
  v_pk    jsonb := '{}'::jsonb;
  i       int;
BEGIN
  IF TG_NARGS = 0 THEN
    v_pk := jsonb_build_object('id', v_row -> 'id');
  ELSE
    FOR i IN 0 .. TG_NARGS - 1 LOOP
      v_pk := v_pk || jsonb_build_object(TG_ARGV[i], v_row -> TG_ARGV[i]);
    END LOOP;
  END IF;
  INSERT INTO audit_log (table_name, row_pk, action, actor_id, old_data, new_data)
  VALUES (TG_TABLE_NAME, v_pk, TG_OP::audit_action, v_actor, v_old, v_new);
  RETURN NULL;                      -- AFTER trigger: return value is ignored
END $$;

CREATE TRIGGER audit_source_document AFTER INSERT OR UPDATE OR DELETE ON source_document
  FOR EACH ROW EXECUTE FUNCTION audit_trigger();
CREATE TRIGGER audit_import_batch    AFTER INSERT OR UPDATE OR DELETE ON import_batch
  FOR EACH ROW EXECUTE FUNCTION audit_trigger();
CREATE TRIGGER audit_import_item     AFTER INSERT OR UPDATE OR DELETE ON import_item
  FOR EACH ROW EXECUTE FUNCTION audit_trigger();
