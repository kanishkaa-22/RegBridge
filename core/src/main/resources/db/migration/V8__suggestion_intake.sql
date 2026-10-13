-- =====================================================================
-- RegBridge — Flyway V8: suggestion intake (the AI service submits mapping suggestions)
-- * role 'service': a non-human account (the AI service) that submits suggestions and never reviews;
--   it can't be a reviewer anywhere, nor create applicability decisions, imports or documents
-- * suggestion_run: one submission (model name and version, counts per outcome); counts written once
-- * mapping.suggestion_run_id + mapping.rationale: every AI suggestion is traceable to its run and says
--   why the pair matches (strict: origin ai_suggested <=> run and rationale); both fixed after insert
-- * mapping.flags: optional warnings from the AI for the reviewer (at most 5, each at most 200 characters,
--   e.g. 'number_mismatch: 15 days vs 14 days'); only on AI suggestions; fixed after insert
-- The service checks everything first; these are safety nets. Audited like every table.
-- Existing ai_suggested rows without a run fail the new CHECK: the seed gives them a run (rebuild).
-- =====================================================================

ALTER TABLE app_user DROP CONSTRAINT app_user_role_check;
ALTER TABLE app_user ADD CONSTRAINT app_user_role_check CHECK (role IN ('admin', 'reviewer', 'viewer', 'service'));

-- ---------------------------------------------------------------------
-- suggestion_run
-- ---------------------------------------------------------------------
CREATE TABLE suggestion_run (
  id                 uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  created_by         uuid NOT NULL REFERENCES app_user(id),
  model_name         text NOT NULL CHECK (nullif(btrim(model_name), '') IS NOT NULL AND length(model_name) <= 100),
  model_version      text NOT NULL CHECK (nullif(btrim(model_version), '') IS NOT NULL AND length(model_version) <= 100),
  idempotency_key    text CHECK (idempotency_key IS NULL
                                 OR (nullif(btrim(idempotency_key), '') IS NOT NULL AND length(idempotency_key) <= 200)),
  submitted          int CHECK (submitted BETWEEN 1 AND 200),
  created            int CHECK (created >= 0),
  skipped            int CHECK (skipped >= 0),
  skipped_by_reason  jsonb CHECK (jsonb_typeof(skipped_by_reason) = 'object'),
  is_synthetic       boolean NOT NULL DEFAULT false,
  created_at         timestamptz NOT NULL DEFAULT now(),
  -- the counts are all set together (at the end of the submission) and add up
  CONSTRAINT suggestion_run_counts CHECK (
    (submitted IS NULL AND created IS NULL AND skipped IS NULL AND skipped_by_reason IS NULL)
    OR (submitted IS NOT NULL AND created IS NOT NULL AND skipped IS NOT NULL AND skipped_by_reason IS NOT NULL
        AND submitted = created + skipped)),
  -- a retry with the same key returns the original run
  CONSTRAINT suggestion_run_idempotency UNIQUE (created_by, idempotency_key)
);
CREATE INDEX suggestion_run_model_idx ON suggestion_run (model_name, model_version);

-- INSERT: only an active service account submits, and the run has the account's kind (synthetic / real)
CREATE FUNCTION suggestion_run_check() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  u app_user;
BEGIN
  SELECT * INTO u FROM app_user WHERE id = NEW.created_by;
  IF u.role IS DISTINCT FROM 'service' OR NOT u.is_active THEN
    RAISE EXCEPTION 'suggestion_run %: only an active service account submits suggestions', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF u.is_synthetic IS DISTINCT FROM NEW.is_synthetic THEN
    RAISE EXCEPTION 'suggestion_run %: run and service account must both be synthetic or both real', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

-- UPDATE: only the counts, and only once (from not set to set)
CREATE FUNCTION suggestion_run_fixed() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF OLD.submitted IS NOT NULL
     OR (to_jsonb(NEW) - 'submitted' - 'created' - 'skipped' - 'skipped_by_reason')
        IS DISTINCT FROM (to_jsonb(OLD) - 'submitted' - 'created' - 'skipped' - 'skipped_by_reason') THEN
    RAISE EXCEPTION 'suggestion_run % is fixed (only its counts are written, once)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER suggestion_run_check BEFORE INSERT ON suggestion_run FOR EACH ROW EXECUTE FUNCTION suggestion_run_check();
CREATE TRIGGER suggestion_run_fixed BEFORE UPDATE ON suggestion_run FOR EACH ROW EXECUTE FUNCTION suggestion_run_fixed();
CREATE TRIGGER audit_suggestion_run AFTER INSERT OR UPDATE OR DELETE ON suggestion_run
  FOR EACH ROW EXECUTE FUNCTION audit_trigger();

-- ---------------------------------------------------------------------
-- mapping: run, rationale and flags
-- ---------------------------------------------------------------------
-- flags are 1 to 5 non-blank strings of at most 200 characters, no NULL elements (no flags = NULL, not '{}')
CREATE FUNCTION valid_suggestion_flags(p_flags text[]) RETURNS boolean
LANGUAGE sql IMMUTABLE AS $$
  SELECT cardinality(p_flags) BETWEEN 1 AND 5
     AND array_position(p_flags, NULL) IS NULL
     AND (SELECT bool_and(nullif(btrim(f), '') IS NOT NULL AND length(f) <= 200) FROM unnest(p_flags) AS f)
$$;

ALTER TABLE mapping
  ADD COLUMN suggestion_run_id uuid REFERENCES suggestion_run(id) ON DELETE RESTRICT,
  ADD COLUMN rationale text CHECK (rationale IS NULL OR (nullif(btrim(rationale), '') IS NOT NULL AND length(rationale) <= 1000)),
  ADD COLUMN flags text[],
  ADD CONSTRAINT mapping_flags_valid CHECK (flags IS NULL OR (valid_suggestion_flags(flags) AND origin::text = 'ai_suggested')),
  -- strict traceability: an AI suggestion always has its run and a rationale, nothing else has a run
  ADD CONSTRAINT mapping_ai_traceable CHECK (
    (origin::text = 'ai_suggested') = (suggestion_run_id IS NOT NULL)
    AND (suggestion_run_id IS NULL) = (rationale IS NULL));
CREATE INDEX mapping_suggestion_run_idx ON mapping (suggestion_run_id) WHERE suggestion_run_id IS NOT NULL;

-- INSERT: a suggestion belongs to its run's account, starts pending and has the run's kind;
-- a service account creates nothing but its own AI suggestions
CREATE FUNCTION mapping_suggestion_check() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  r suggestion_run;
BEGIN
  IF NEW.suggestion_run_id IS NOT NULL THEN
    SELECT * INTO r FROM suggestion_run WHERE id = NEW.suggestion_run_id;
    IF NEW.created_by IS DISTINCT FROM r.created_by OR NEW.status <> 'pending'
       OR NEW.is_synthetic IS DISTINCT FROM r.is_synthetic THEN
      RAISE EXCEPTION 'mapping %: an AI suggestion is created pending by its run''s service account, with the run''s kind', NEW.id
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF EXISTS (SELECT 1 FROM app_user WHERE id = NEW.created_by AND role = 'service') THEN
    RAISE EXCEPTION 'mapping %: a service account only creates AI suggestions with a run', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE FUNCTION mapping_suggestion_fixed() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.suggestion_run_id IS DISTINCT FROM OLD.suggestion_run_id OR NEW.rationale IS DISTINCT FROM OLD.rationale
     OR NEW.flags IS DISTINCT FROM OLD.flags THEN
    RAISE EXCEPTION 'mapping %: suggestion_run_id, rationale and flags cannot be changed after insert', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER mapping_suggestion_check BEFORE INSERT ON mapping FOR EACH ROW EXECUTE FUNCTION mapping_suggestion_check();
CREATE TRIGGER mapping_suggestion_fixed BEFORE UPDATE OF suggestion_run_id, rationale, flags ON mapping
  FOR EACH ROW EXECUTE FUNCTION mapping_suggestion_fixed();

-- ---------------------------------------------------------------------
-- a service account never reviews, and never creates decisions, imports or documents
-- (the arguments name the user columns to check)
-- ---------------------------------------------------------------------
CREATE FUNCTION no_service_user() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  i int;
  v_user uuid;
BEGIN
  FOR i IN 0 .. TG_NARGS - 1 LOOP
    v_user := (to_jsonb(NEW) ->> TG_ARGV[i])::uuid;
    IF v_user IS NOT NULL AND EXISTS (SELECT 1 FROM app_user WHERE id = v_user AND role = 'service') THEN
      RAISE EXCEPTION '%.%: a service account can''t be % here', TG_TABLE_NAME, TG_ARGV[i], TG_ARGV[i]
        USING ERRCODE = 'check_violation';
    END IF;
  END LOOP;
  RETURN NEW;
END $$;

CREATE TRIGGER mapping_no_service_reviewer BEFORE INSERT OR UPDATE OF reviewer_id ON mapping
  FOR EACH ROW EXECUTE FUNCTION no_service_user('reviewer_id');
CREATE TRIGGER applicability_no_service_user BEFORE INSERT OR UPDATE OF reviewer_id ON applicability_decision
  FOR EACH ROW EXECUTE FUNCTION no_service_user('created_by', 'reviewer_id');
CREATE TRIGGER import_batch_no_service_user BEFORE INSERT OR UPDATE OF reviewer_id ON import_batch
  FOR EACH ROW EXECUTE FUNCTION no_service_user('created_by', 'reviewer_id');
CREATE TRIGGER source_document_no_service_user BEFORE INSERT ON source_document
  FOR EACH ROW EXECUTE FUNCTION no_service_user('uploaded_by');
