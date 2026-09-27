-- =====================================================================
-- RegBridge — Flyway V1: initial schema (never edit once applied; add V2__... instead)
-- Target: PostgreSQL 18
-- Scope : Indian general insurance, regulated by IRDAI. Currency INR.
--
--   regulator -> regulation -> source_snapshot
--                          \-> requirement  <->  mapping  <->  artifact -> product
--                                                             in_force_policy -> policy_artifact
--
-- Structure only: no reference data. Real regulators (e.g. IRDAI) are
-- loaded as data into `regbridge`; synthetic data lives in `regbridge_dev`.
-- =====================================================================

CREATE EXTENSION IF NOT EXISTS btree_gist;  -- equality on uuid/enum inside GiST exclusion constraints
-- gen_random_uuid() is built into PostgreSQL 13+, so pgcrypto is not needed.

-- ---------------------------------------------------------------------
-- Enums
-- ---------------------------------------------------------------------
CREATE TYPE artifact_type  AS ENUM ('form', 'rule', 'rate', 'guideline');
CREATE TYPE mapping_status AS ENUM ('pending', 'approved', 'rejected');
CREATE TYPE mapping_origin AS ENUM ('manual', 'ai_suggested', 'imported');
CREATE TYPE policy_status  AS ENUM ('in_force', 'cancelled', 'expired');
CREATE TYPE audit_action   AS ENUM ('INSERT', 'UPDATE', 'DELETE');

-- ---------------------------------------------------------------------
-- Shared trigger functions
-- ---------------------------------------------------------------------
CREATE FUNCTION set_updated_at() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  NEW.updated_at := now();
  RETURN NEW;
END $$;

-- is_synthetic is fixed at insert. Otherwise a row could be flipped after
-- it is linked, which would get around the synthetic/real mixing guards.
CREATE FUNCTION synthetic_flag_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.is_synthetic IS DISTINCT FROM OLD.is_synthetic THEN
    RAISE EXCEPTION '%.is_synthetic cannot be changed after insert', TG_TABLE_NAME;
  END IF;
  RETURN NEW;
END $$;

-- A child row must be synthetic exactly when its parent is.
-- Trigger arguments: parent table, foreign key column in the child.
CREATE FUNCTION check_parent_synthetic() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  p_syn boolean;
BEGIN
  EXECUTE format('SELECT is_synthetic FROM %I WHERE id = $1', TG_ARGV[0])
     INTO p_syn
    USING (to_jsonb(NEW) ->> TG_ARGV[1])::uuid;
  IF p_syn IS NOT NULL AND p_syn <> NEW.is_synthetic THEN   -- missing parent: the FK reports it
    RAISE EXCEPTION '%.is_synthetic (%) must match its parent % (%)',
      TG_TABLE_NAME, NEW.is_synthetic, TG_ARGV[0], p_syn;
  END IF;
  RETURN NEW;
END $$;

-- ---------------------------------------------------------------------
-- Users (reviewers / admins)
-- ---------------------------------------------------------------------
CREATE TABLE app_user (
  id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  email         text NOT NULL,
  display_name  text NOT NULL,
  role          text NOT NULL DEFAULT 'reviewer'
                CHECK (role IN ('admin', 'reviewer', 'viewer')),
  is_active     boolean NOT NULL DEFAULT true,
  is_synthetic  boolean NOT NULL DEFAULT false,
  created_at    timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX app_user_email_uq ON app_user (lower(email));

-- ---------------------------------------------------------------------
-- Regulators (IRDAI; the synthetic data uses a fictitious one)
-- Jurisdiction: 'IN' = India-wide; 'IN-MH' etc. only where a state matters.
-- ---------------------------------------------------------------------
CREATE TABLE regulator (
  id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  code          text NOT NULL UNIQUE,          -- 'IRDAI'
  name          text NOT NULL,                 -- 'Insurance Regulatory and Development Authority of India'
  jurisdiction  text NOT NULL DEFAULT 'IN'
                CHECK (jurisdiction ~ '^IN(-[A-Z]{2})?$'),
  website       text,
  feed_url      text,                          -- endpoint the ingester polls (later)
  is_synthetic  boolean NOT NULL DEFAULT false
);

-- ---------------------------------------------------------------------
-- Regulations (a whole regulation / master circular / circular / guideline)
-- ---------------------------------------------------------------------
CREATE TABLE regulation (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  regulator_id    uuid NOT NULL REFERENCES regulator(id) ON DELETE RESTRICT,
  citation        text NOT NULL,               -- IRDAI reference no., e.g. 'IRDAI/.../CIR/.../2024'
  title           text NOT NULL,               -- e.g. '... (Protection of Policyholders'' Interests) Regulations, 2024'
  doc_type        text,                        -- 'regulations', 'master_circular', 'circular', 'guidelines', 'act'
  published_date  date,
  effective_date  date,
  repealed_date   date,
  url             text NOT NULL,
  is_synthetic    boolean NOT NULL DEFAULT false,
  created_at      timestamptz NOT NULL DEFAULT now(),
  updated_at      timestamptz NOT NULL DEFAULT now(),
  UNIQUE (regulator_id, citation),
  CHECK (repealed_date IS NULL OR effective_date IS NULL OR repealed_date >= effective_date)
);

-- ---------------------------------------------------------------------
-- Source snapshots (provenance: exactly what was retrieved, and when)
-- ---------------------------------------------------------------------
CREATE TABLE source_snapshot (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  regulation_id   uuid NOT NULL REFERENCES regulation(id) ON DELETE RESTRICT,
  url             text NOT NULL,
  retrieved_at    timestamptz NOT NULL DEFAULT now(),
  http_status     int,
  content_type    text,                        -- 'application/pdf', 'text/html'
  content_sha256  text NOT NULL CHECK (content_sha256 ~ '^[0-9a-f]{64}$'),
  storage_path    text,                        -- where the raw file is kept
  is_synthetic    boolean NOT NULL DEFAULT false,
  UNIQUE (regulation_id, content_sha256),      -- same bytes twice = no new snapshot
  UNIQUE (regulation_id, id)                   -- target of requirement's composite FK
);

-- ---------------------------------------------------------------------
-- Requirements (atomic obligations, stored verbatim)
-- Immutable: changed wording = new row with supersedes_id -> old row.
-- Only is_current may be updated; deleting is allowed only for synthetic rows.
-- ---------------------------------------------------------------------
CREATE TABLE requirement (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  regulation_id   uuid NOT NULL REFERENCES regulation(id) ON DELETE RESTRICT,
  snapshot_id     uuid,
  section         text NOT NULL,               -- 'Regulation 7(2)', 'Para 4.1'
  verbatim_text   text NOT NULL,               -- exact source wording, never paraphrased
  source          text NOT NULL,               -- human label for the source document
  url             text NOT NULL,               -- deep link (page / anchor where possible)
  retrieval_date  timestamptz NOT NULL,
  text_md5        text GENERATED ALWAYS AS (md5(verbatim_text)) STORED,
  supersedes_id   uuid UNIQUE,                 -- a version can be superseded only once
  is_current      boolean NOT NULL DEFAULT true,
  search_tsv      tsvector GENERATED ALWAYS AS (to_tsvector('english', verbatim_text)) STORED,  -- IRDAI publishes in English (and Hindi)
  is_synthetic    boolean NOT NULL DEFAULT false,
  created_at      timestamptz NOT NULL DEFAULT now(),
  UNIQUE (regulation_id, id),                  -- target of the supersedes FK
  CHECK (supersedes_id IS NULL OR supersedes_id <> id),
  -- composite FKs: the snapshot and the superseded requirement must belong to the same regulation
  FOREIGN KEY (regulation_id, snapshot_id)   REFERENCES source_snapshot (regulation_id, id) ON DELETE RESTRICT,
  FOREIGN KEY (regulation_id, supersedes_id) REFERENCES requirement (regulation_id, id)
);
-- only one current version of a section per regulation
CREATE UNIQUE INDEX requirement_current_section_uq
  ON requirement (regulation_id, section) WHERE is_current;
CREATE INDEX requirement_search_idx   ON requirement USING gin (search_tsv);
CREATE INDEX requirement_snapshot_idx ON requirement (snapshot_id);

CREATE FUNCTION requirement_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    IF NOT OLD.is_synthetic THEN
      RAISE EXCEPTION 'requirement % is real data and cannot be deleted', OLD.id;
    END IF;
    RETURN OLD;
  END IF;
  -- generated columns are left out: they are not computed yet in a BEFORE trigger
  IF (to_jsonb(NEW) - 'is_current' - 'text_md5' - 'search_tsv')
     IS DISTINCT FROM
     (to_jsonb(OLD) - 'is_current' - 'text_md5' - 'search_tsv') THEN
    RAISE EXCEPTION 'requirement % is immutable; only is_current may change (insert a new row to change wording)', OLD.id;
  END IF;
  RETURN NEW;
END $$;

-- ---------------------------------------------------------------------
-- Products (e.g. a commercial vehicle package policy)
-- ---------------------------------------------------------------------
CREATE TABLE product (
  id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  code              text NOT NULL UNIQUE,      -- 'CV-PKG', 'EC-STD', 'CGL-OCC'
  name              text NOT NULL,
  line_of_business  text,                      -- 'motor_commercial', 'employees_compensation', 'liability'
  jurisdiction      text NOT NULL DEFAULT 'IN'
                    CHECK (jurisdiction ~ '^IN(-[A-Z]{2})?$'),
  is_synthetic      boolean NOT NULL DEFAULT false,
  created_at        timestamptz NOT NULL DEFAULT now(),
  updated_at        timestamptz NOT NULL DEFAULT now()
);

-- ---------------------------------------------------------------------
-- Artifacts (forms, rules, rates, guidelines), versioned with effective periods
-- ---------------------------------------------------------------------
CREATE TABLE artifact (
  id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  product_id       uuid NOT NULL REFERENCES product(id) ON DELETE RESTRICT,
  type             artifact_type NOT NULL,
  artifact_code    text NOT NULL,              -- wording / endorsement no., rule id, rate table id
  version          integer NOT NULL DEFAULT 1 CHECK (version >= 1),
  title            text NOT NULL,
  body             text,                       -- extracted text (for search / AI)
  attributes       jsonb NOT NULL DEFAULT '{}'::jsonb,  -- structured content: rate rows (INR), rule logic
  storage_path     text,                       -- original PDF/DOCX
  effective_date   date NOT NULL,
  expiration_date  date,                       -- NULL = still in force
  validity         daterange GENERATED ALWAYS AS
                     (daterange(effective_date, expiration_date, '[)')) STORED,
  is_synthetic     boolean NOT NULL DEFAULT false,
  created_at       timestamptz NOT NULL DEFAULT now(),
  updated_at       timestamptz NOT NULL DEFAULT now(),
  CHECK (expiration_date IS NULL OR expiration_date > effective_date),
  UNIQUE (product_id, type, artifact_code, version),
  -- two versions of the same artifact can never be in force on the same day
  EXCLUDE USING gist (product_id WITH =, type WITH =, artifact_code WITH =, validity WITH &&)
);
CREATE INDEX artifact_validity_idx   ON artifact USING gist (validity);
CREATE INDEX artifact_attributes_idx ON artifact USING gin (attributes);

-- ---------------------------------------------------------------------
-- In-force policies (a customer's policy; not an artifact type)
-- Amounts in INR. GST and stamp duty are shown separately, as on an
-- Indian policy schedule; stamp duty depends on the state, hence state_code.
-- ---------------------------------------------------------------------
CREATE TABLE in_force_policy (
  id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  policy_number    text NOT NULL UNIQUE,
  product_id       uuid NOT NULL REFERENCES product(id) ON DELETE RESTRICT,
  insured_name     text NOT NULL,
  state_code       char(2) NOT NULL CHECK (state_code ~ '^[A-Z]{2}$'),  -- ISO 3166-2:IN suffix: 'MH', 'KA', 'DL'
  effective_date   date NOT NULL,
  expiration_date  date NOT NULL,
  status           policy_status NOT NULL DEFAULT 'in_force',
  exposure         jsonb NOT NULL DEFAULT '{}'::jsonb,   -- rating inputs: vehicles / wages / turnover
  currency         char(3) NOT NULL DEFAULT 'INR' CHECK (currency = 'INR'),
  net_premium      numeric(14,2) NOT NULL CHECK (net_premium  >= 0),
  gst_amount       numeric(14,2) NOT NULL CHECK (gst_amount   >= 0),
  stamp_duty       numeric(14,2) NOT NULL CHECK (stamp_duty   >= 0),
  total_premium    numeric(14,2) NOT NULL,
  is_synthetic     boolean NOT NULL DEFAULT false,
  created_at       timestamptz NOT NULL DEFAULT now(),
  updated_at       timestamptz NOT NULL DEFAULT now(),
  CHECK (expiration_date > effective_date),
  CHECK (total_premium = net_premium + gst_amount + stamp_duty)
);
CREATE INDEX in_force_policy_product_idx ON in_force_policy (product_id, effective_date);
CREATE INDEX in_force_policy_state_idx   ON in_force_policy (state_code);

-- ---------------------------------------------------------------------
-- Which artifact versions each policy was issued with
-- ---------------------------------------------------------------------
CREATE TABLE policy_artifact (
  policy_id    uuid NOT NULL REFERENCES in_force_policy(id) ON DELETE CASCADE,
  artifact_id  uuid NOT NULL REFERENCES artifact(id)        ON DELETE RESTRICT,
  PRIMARY KEY (policy_id, artifact_id)
);
CREATE INDEX policy_artifact_artifact_idx ON policy_artifact (artifact_id);

-- The artifact must belong to the policy's product, be in force on the
-- policy's effective date, and be synthetic exactly when the policy is.
CREATE FUNCTION check_policy_artifact() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  p_product uuid; p_eff date;       p_syn boolean;
  a_product uuid; a_valid daterange; a_syn boolean;
BEGIN
  SELECT product_id, effective_date, is_synthetic INTO p_product, p_eff, p_syn
    FROM in_force_policy WHERE id = NEW.policy_id;
  SELECT product_id, validity, is_synthetic INTO a_product, a_valid, a_syn
    FROM artifact WHERE id = NEW.artifact_id;
  IF p_product IS NULL OR a_product IS NULL THEN
    RETURN NEW;                     -- missing parent: let the foreign key report it
  END IF;
  IF p_syn <> a_syn THEN
    RAISE EXCEPTION 'cannot link synthetic and real rows (policy %, artifact %)',
      NEW.policy_id, NEW.artifact_id;
  END IF;
  IF a_product <> p_product THEN
    RAISE EXCEPTION 'artifact % belongs to a different product than policy %',
      NEW.artifact_id, NEW.policy_id;
  END IF;
  IF NOT (a_valid @> p_eff) THEN
    RAISE EXCEPTION 'artifact % is not in force on the policy effective date %',
      NEW.artifact_id, p_eff;
  END IF;
  RETURN NEW;
END $$;

-- ---------------------------------------------------------------------
-- Mappings (requirement <-> artifact). AI only suggests; a human decides.
-- ---------------------------------------------------------------------
CREATE TABLE mapping (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  requirement_id  uuid NOT NULL REFERENCES requirement(id) ON DELETE RESTRICT,
  artifact_id     uuid NOT NULL REFERENCES artifact(id)    ON DELETE RESTRICT,
  status          mapping_status NOT NULL DEFAULT 'pending',
  origin          mapping_origin NOT NULL DEFAULT 'manual',
  confidence      numeric(4,3) CHECK (confidence BETWEEN 0 AND 1),
  reviewer_id     uuid REFERENCES app_user(id),
  reviewed_at     timestamptz,
  comment         text,
  created_by      uuid REFERENCES app_user(id),
  is_synthetic    boolean NOT NULL DEFAULT false,
  created_at      timestamptz NOT NULL DEFAULT now(),
  updated_at      timestamptz NOT NULL DEFAULT now(),
  UNIQUE (requirement_id, artifact_id),
  -- an AI suggestion must say how confident it is
  CHECK (origin <> 'ai_suggested' OR confidence IS NOT NULL),
  -- a decision must say who made it and when
  CHECK (status = 'pending' OR (reviewer_id IS NOT NULL AND reviewed_at IS NOT NULL)),
  -- rejections must explain why
  CHECK (status <> 'rejected' OR nullif(btrim(comment), '') IS NOT NULL)
);
CREATE INDEX mapping_artifact_idx ON mapping (artifact_id);
CREATE INDEX mapping_pending_idx  ON mapping (created_at) WHERE status = 'pending';

-- Requirement, artifact and mapping must all be synthetic or all real.
-- A real mapping may not name a synthetic user; a synthetic mapping may
-- name a real user (developers testing review in regbridge_dev).
CREATE FUNCTION check_mapping_synthetic() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  r_syn boolean; a_syn boolean;
BEGIN
  SELECT is_synthetic INTO r_syn FROM requirement WHERE id = NEW.requirement_id;
  SELECT is_synthetic INTO a_syn FROM artifact    WHERE id = NEW.artifact_id;
  IF r_syn IS DISTINCT FROM NEW.is_synthetic AND r_syn IS NOT NULL
     OR a_syn IS DISTINCT FROM NEW.is_synthetic AND a_syn IS NOT NULL THEN
    RAISE EXCEPTION 'mapping %: requirement, artifact and mapping must all be synthetic or all real', NEW.id;
  END IF;
  IF NOT NEW.is_synthetic AND EXISTS (
       SELECT 1 FROM app_user
        WHERE id IN (NEW.reviewer_id, NEW.created_by) AND is_synthetic) THEN
    RAISE EXCEPTION 'mapping %: a real mapping cannot reference a synthetic user', NEW.id;
  END IF;
  RETURN NEW;
END $$;

-- ---------------------------------------------------------------------
-- Audit log (append-only, filled by triggers on every table)
-- The app sets the acting user per transaction:
--   SELECT set_config('app.user_id', '<uuid>', true);   -- true = this transaction only
-- row_pk is jsonb so composite keys fit: {"id": ...} or
-- {"policy_id": ..., "artifact_id": ...}.
-- ---------------------------------------------------------------------
CREATE TABLE audit_log (
  id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  table_name  text NOT NULL,
  row_pk      jsonb NOT NULL,
  action      audit_action NOT NULL,
  actor_id    uuid,                            -- no FK: audit rows outlive users
  changed_at  timestamptz NOT NULL DEFAULT now(),
  old_data    jsonb,
  new_data    jsonb
);
CREATE INDEX audit_log_row_idx ON audit_log (table_name, row_pk, changed_at);

-- Trigger arguments = primary key column names (default: 'id').
-- search_tsv is dropped from the snapshot; it is derived and bulky.
CREATE FUNCTION audit_trigger() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  v_actor uuid  := nullif(current_setting('app.user_id', true), '')::uuid;
  v_old   jsonb := CASE WHEN TG_OP <> 'INSERT' THEN to_jsonb(OLD) - 'search_tsv' END;
  v_new   jsonb := CASE WHEN TG_OP <> 'DELETE' THEN to_jsonb(NEW) - 'search_tsv' END;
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

-- The audit trail itself cannot be changed, deleted or truncated.
CREATE FUNCTION audit_log_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'audit_log is append-only';
END $$;
CREATE TRIGGER audit_log_no_change   BEFORE UPDATE OR DELETE ON audit_log
  FOR EACH ROW EXECUTE FUNCTION audit_log_immutable();
CREATE TRIGGER audit_log_no_truncate BEFORE TRUNCATE ON audit_log
  FOR EACH STATEMENT EXECUTE FUNCTION audit_log_immutable();

-- ---------------------------------------------------------------------
-- Trigger wiring
-- ---------------------------------------------------------------------
-- updated_at
CREATE TRIGGER regulation_updated_at      BEFORE UPDATE ON regulation      FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER product_updated_at         BEFORE UPDATE ON product         FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER artifact_updated_at        BEFORE UPDATE ON artifact        FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER in_force_policy_updated_at BEFORE UPDATE ON in_force_policy FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER mapping_updated_at         BEFORE UPDATE ON mapping         FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- is_synthetic fixed at insert (requirement is covered by requirement_guard)
CREATE TRIGGER app_user_synthetic_fixed        BEFORE UPDATE OF is_synthetic ON app_user        FOR EACH ROW EXECUTE FUNCTION synthetic_flag_immutable();
CREATE TRIGGER regulator_synthetic_fixed       BEFORE UPDATE OF is_synthetic ON regulator       FOR EACH ROW EXECUTE FUNCTION synthetic_flag_immutable();
CREATE TRIGGER regulation_synthetic_fixed      BEFORE UPDATE OF is_synthetic ON regulation      FOR EACH ROW EXECUTE FUNCTION synthetic_flag_immutable();
CREATE TRIGGER source_snapshot_synthetic_fixed BEFORE UPDATE OF is_synthetic ON source_snapshot FOR EACH ROW EXECUTE FUNCTION synthetic_flag_immutable();
CREATE TRIGGER product_synthetic_fixed         BEFORE UPDATE OF is_synthetic ON product         FOR EACH ROW EXECUTE FUNCTION synthetic_flag_immutable();
CREATE TRIGGER artifact_synthetic_fixed        BEFORE UPDATE OF is_synthetic ON artifact        FOR EACH ROW EXECUTE FUNCTION synthetic_flag_immutable();
CREATE TRIGGER in_force_policy_synthetic_fixed BEFORE UPDATE OF is_synthetic ON in_force_policy FOR EACH ROW EXECUTE FUNCTION synthetic_flag_immutable();
CREATE TRIGGER mapping_synthetic_fixed         BEFORE UPDATE OF is_synthetic ON mapping         FOR EACH ROW EXECUTE FUNCTION synthetic_flag_immutable();

-- synthetic/real mixing: parent -> child
CREATE TRIGGER regulation_parent_synthetic      BEFORE INSERT OR UPDATE OF regulator_id  ON regulation      FOR EACH ROW EXECUTE FUNCTION check_parent_synthetic('regulator',  'regulator_id');
CREATE TRIGGER source_snapshot_parent_synthetic BEFORE INSERT OR UPDATE OF regulation_id ON source_snapshot FOR EACH ROW EXECUTE FUNCTION check_parent_synthetic('regulation', 'regulation_id');
CREATE TRIGGER requirement_parent_synthetic     BEFORE INSERT OR UPDATE OF regulation_id ON requirement     FOR EACH ROW EXECUTE FUNCTION check_parent_synthetic('regulation', 'regulation_id');
CREATE TRIGGER artifact_parent_synthetic        BEFORE INSERT OR UPDATE OF product_id    ON artifact        FOR EACH ROW EXECUTE FUNCTION check_parent_synthetic('product',    'product_id');
CREATE TRIGGER in_force_policy_parent_synthetic BEFORE INSERT OR UPDATE OF product_id    ON in_force_policy FOR EACH ROW EXECUTE FUNCTION check_parent_synthetic('product',    'product_id');

-- integrity guards
CREATE TRIGGER requirement_guard          BEFORE UPDATE OR DELETE ON requirement     FOR EACH ROW EXECUTE FUNCTION requirement_guard();
CREATE TRIGGER policy_artifact_check      BEFORE INSERT OR UPDATE ON policy_artifact FOR EACH ROW EXECUTE FUNCTION check_policy_artifact();
CREATE TRIGGER mapping_synthetic_check    BEFORE INSERT OR UPDATE ON mapping         FOR EACH ROW EXECUTE FUNCTION check_mapping_synthetic();

-- audit: every table
CREATE TRIGGER audit_app_user        AFTER INSERT OR UPDATE OR DELETE ON app_user        FOR EACH ROW EXECUTE FUNCTION audit_trigger();
CREATE TRIGGER audit_regulator       AFTER INSERT OR UPDATE OR DELETE ON regulator       FOR EACH ROW EXECUTE FUNCTION audit_trigger();
CREATE TRIGGER audit_regulation      AFTER INSERT OR UPDATE OR DELETE ON regulation      FOR EACH ROW EXECUTE FUNCTION audit_trigger();
CREATE TRIGGER audit_source_snapshot AFTER INSERT OR UPDATE OR DELETE ON source_snapshot FOR EACH ROW EXECUTE FUNCTION audit_trigger();
CREATE TRIGGER audit_requirement     AFTER INSERT OR UPDATE OR DELETE ON requirement     FOR EACH ROW EXECUTE FUNCTION audit_trigger();
CREATE TRIGGER audit_product         AFTER INSERT OR UPDATE OR DELETE ON product         FOR EACH ROW EXECUTE FUNCTION audit_trigger();
CREATE TRIGGER audit_artifact        AFTER INSERT OR UPDATE OR DELETE ON artifact        FOR EACH ROW EXECUTE FUNCTION audit_trigger();
CREATE TRIGGER audit_in_force_policy AFTER INSERT OR UPDATE OR DELETE ON in_force_policy FOR EACH ROW EXECUTE FUNCTION audit_trigger();
CREATE TRIGGER audit_policy_artifact AFTER INSERT OR UPDATE OR DELETE ON policy_artifact FOR EACH ROW EXECUTE FUNCTION audit_trigger('policy_id', 'artifact_id');
CREATE TRIGGER audit_mapping         AFTER INSERT OR UPDATE OR DELETE ON mapping         FOR EACH ROW EXECUTE FUNCTION audit_trigger();

-- ---------------------------------------------------------------------
-- View: coverage gaps (current requirements and their mapping counts)
-- ---------------------------------------------------------------------
CREATE VIEW v_requirement_coverage AS
SELECT r.id AS requirement_id,
       rg.citation,
       r.section,
       r.is_synthetic,
       count(m.id) FILTER (WHERE m.status = 'approved') AS approved_mappings,
       count(m.id) FILTER (WHERE m.status = 'pending')  AS pending_mappings
FROM requirement r
JOIN regulation rg ON rg.id = r.regulation_id
LEFT JOIN mapping m ON m.requirement_id = r.id
WHERE r.is_current
GROUP BY r.id, rg.citation, r.section, r.is_synthetic;
