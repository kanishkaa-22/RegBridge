-- RegBridge schema draft = 001_schema.sql + 002_policies_and_synthetic_flags.sql (merged)
-- =====================================================================
-- RegBridge — PostgreSQL schema v1  (tested on PostgreSQL 16)
-- Regulations -> Requirements  <->  Mappings  <->  Artifacts -> Products
-- =====================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;    -- gen_random_uuid()
CREATE EXTENSION IF NOT EXISTS btree_gist;  -- equality inside GiST exclusion constraints
-- CREATE EXTENSION IF NOT EXISTS vector;   -- optional later: embeddings for ML-suggested mappings

-- ---------------------------------------------------------------------
-- Enums
-- ---------------------------------------------------------------------
CREATE TYPE artifact_type  AS ENUM ('form', 'rule', 'rate', 'policy');
CREATE TYPE mapping_status AS ENUM ('pending', 'approved', 'rejected');
CREATE TYPE mapping_origin AS ENUM ('manual', 'ml_suggested', 'imported');
CREATE TYPE audit_action   AS ENUM ('INSERT', 'UPDATE', 'DELETE');

-- ---------------------------------------------------------------------
-- Shared trigger: keep updated_at honest
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION set_updated_at() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  NEW.updated_at := now();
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
  created_at    timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX app_user_email_uq ON app_user (lower(email));

-- ---------------------------------------------------------------------
-- Regulators / sources (RBI, SEBI, IRDAI, eCFR, ...)
-- ---------------------------------------------------------------------
CREATE TABLE regulator (
  id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  code          text NOT NULL UNIQUE,          -- 'RBI', 'SEBI', 'IRDAI', 'ECFR'
  name          text NOT NULL,
  jurisdiction  text NOT NULL,                 -- 'IN', 'US', 'US-CA', 'EU'
  website       text,
  feed_url      text                           -- RSS/API endpoint the ingester polls
);

-- ---------------------------------------------------------------------
-- Regulations (a whole circular / master direction / CFR part)
-- ---------------------------------------------------------------------
CREATE TABLE regulation (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  regulator_id    uuid NOT NULL REFERENCES regulator(id) ON DELETE RESTRICT,
  citation        text NOT NULL,               -- 'RBI/2023-24/53', '12 CFR Part 1026'
  title           text NOT NULL,
  doc_type        text,                        -- 'master_direction', 'circular', 'act', 'rule'
  published_date  date,
  effective_date  date,
  repealed_date   date,
  url             text NOT NULL,
  created_at      timestamptz NOT NULL DEFAULT now(),
  updated_at      timestamptz NOT NULL DEFAULT now(),
  UNIQUE (regulator_id, citation),
  CHECK (repealed_date IS NULL OR effective_date IS NULL OR repealed_date >= effective_date)
);
CREATE TRIGGER regulation_updated_at BEFORE UPDATE ON regulation
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------
-- Raw source snapshots (provenance: exactly what we downloaded, when)
-- ---------------------------------------------------------------------
CREATE TABLE source_snapshot (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  regulation_id   uuid NOT NULL REFERENCES regulation(id) ON DELETE CASCADE,
  url             text NOT NULL,
  retrieved_at    timestamptz NOT NULL DEFAULT now(),
  http_status     int,
  content_type    text,                        -- 'application/pdf', 'text/html', 'application/xml'
  content_sha256  text NOT NULL,               -- computed by the ingester; detects changes
  storage_path    text,                        -- e.g. s3://regbridge-raw/rbi/2024/xyz.pdf
  UNIQUE (regulation_id, content_sha256)       -- same bytes twice = no new snapshot
);

-- ---------------------------------------------------------------------
-- Requirements (atomic obligations extracted from a regulation)
-- ---------------------------------------------------------------------
CREATE TABLE requirement (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  regulation_id   uuid NOT NULL REFERENCES regulation(id) ON DELETE RESTRICT,
  snapshot_id     uuid REFERENCES source_snapshot(id) ON DELETE SET NULL,
  section         text NOT NULL,               -- '§ 1026.18(b)', 'Para 5.2.1'
  verbatim_text   text NOT NULL,               -- never paraphrased; exact source wording
  source          text NOT NULL,               -- human label: 'RBI Master Direction – KYC, 2016'
  url             text NOT NULL,               -- deep link (with #anchor/page if possible)
  retrieval_date  timestamptz NOT NULL,
  text_md5        text GENERATED ALWAYS AS (md5(verbatim_text)) STORED,
  supersedes_id   uuid REFERENCES requirement(id),  -- older version this one replaces
  is_current      boolean NOT NULL DEFAULT true,
  search_tsv      tsvector GENERATED ALWAYS AS (to_tsvector('english', verbatim_text)) STORED,
  created_at      timestamptz NOT NULL DEFAULT now(),
  CHECK (supersedes_id IS NULL OR supersedes_id <> id)
);
-- only one *current* version of a given section per regulation
CREATE UNIQUE INDEX requirement_current_section_uq
  ON requirement (regulation_id, section) WHERE is_current;
CREATE INDEX requirement_search_idx     ON requirement USING gin (search_tsv);
CREATE INDEX requirement_regulation_idx ON requirement (regulation_id);

-- ---------------------------------------------------------------------
-- Products (the thing artifacts belong to: a loan product, a policy line...)
-- ---------------------------------------------------------------------
CREATE TABLE product (
  id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  code              text NOT NULL UNIQUE,      -- 'PL-STD', 'HO3-TN'
  name              text NOT NULL,
  line_of_business  text,                      -- 'personal_loan', 'homeowners', 'health'
  jurisdiction      text,
  created_at        timestamptz NOT NULL DEFAULT now()
);

-- ---------------------------------------------------------------------
-- Artifacts (forms, rules, rates, policies) with effective periods
-- ---------------------------------------------------------------------
CREATE TABLE artifact (
  id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  product_id       uuid NOT NULL REFERENCES product(id) ON DELETE RESTRICT,
  type             artifact_type NOT NULL,
  artifact_code    text NOT NULL,              -- form number, rate table id, rule id
  version          text NOT NULL DEFAULT '1',
  title            text NOT NULL,
  body             text,                       -- extracted text (for search / ML)
  storage_path     text,                       -- original PDF/DOCX
  effective_date   date NOT NULL,
  expiration_date  date,                       -- NULL = still in force
  validity         daterange GENERATED ALWAYS AS
                     (daterange(effective_date, expiration_date, '[)')) STORED,
  created_at       timestamptz NOT NULL DEFAULT now(),
  updated_at       timestamptz NOT NULL DEFAULT now(),
  CHECK (expiration_date IS NULL OR expiration_date > effective_date),
  UNIQUE (product_id, type, artifact_code, version),
  -- two versions of the same artifact can never be in force on the same day
  EXCLUDE USING gist (product_id WITH =, type WITH =, artifact_code WITH =, validity WITH &&)
);
CREATE INDEX artifact_validity_idx ON artifact USING gist (validity);
CREATE TRIGGER artifact_updated_at BEFORE UPDATE ON artifact
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------
-- Mappings (requirement <-> artifact) with human review
-- ---------------------------------------------------------------------
CREATE TABLE mapping (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  requirement_id  uuid NOT NULL REFERENCES requirement(id) ON DELETE RESTRICT,
  artifact_id     uuid NOT NULL REFERENCES artifact(id)    ON DELETE RESTRICT,
  status          mapping_status NOT NULL DEFAULT 'pending',
  origin          mapping_origin NOT NULL DEFAULT 'manual',
  confidence      numeric(4,3) CHECK (confidence BETWEEN 0 AND 1),  -- for ML suggestions
  reviewer_id     uuid REFERENCES app_user(id),
  reviewed_at     timestamptz,
  comment         text,
  created_by      uuid REFERENCES app_user(id),
  created_at      timestamptz NOT NULL DEFAULT now(),
  updated_at      timestamptz NOT NULL DEFAULT now(),
  UNIQUE (requirement_id, artifact_id),
  -- a decision must say who made it and when
  CHECK (status = 'pending' OR (reviewer_id IS NOT NULL AND reviewed_at IS NOT NULL)),
  -- rejections must explain why
  CHECK (status <> 'rejected' OR nullif(btrim(comment), '') IS NOT NULL)
);
CREATE INDEX mapping_artifact_idx ON mapping (artifact_id);
CREATE INDEX mapping_pending_idx  ON mapping (created_at) WHERE status = 'pending';
CREATE TRIGGER mapping_updated_at BEFORE UPDATE ON mapping
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------
-- Audit log (append-only, filled by triggers)
-- The app sets the acting user per transaction:
--   SELECT set_config('app.user_id', '<uuid>', true);   -- true = this transaction only
-- ---------------------------------------------------------------------
CREATE TABLE audit_log (
  id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  table_name  text NOT NULL,
  row_id      uuid NOT NULL,
  action      audit_action NOT NULL,
  actor_id    uuid,
  changed_at  timestamptz NOT NULL DEFAULT now(),
  old_data    jsonb,
  new_data    jsonb
);
CREATE INDEX audit_log_row_idx ON audit_log (table_name, row_id, changed_at);

CREATE OR REPLACE FUNCTION audit_trigger() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  v_actor uuid := nullif(current_setting('app.user_id', true), '')::uuid;
BEGIN
  IF TG_OP = 'DELETE' THEN
    INSERT INTO audit_log (table_name, row_id, action, actor_id, old_data)
    VALUES (TG_TABLE_NAME, OLD.id, 'DELETE', v_actor, to_jsonb(OLD));
    RETURN OLD;
  ELSIF TG_OP = 'UPDATE' THEN
    INSERT INTO audit_log (table_name, row_id, action, actor_id, old_data, new_data)
    VALUES (TG_TABLE_NAME, NEW.id, 'UPDATE', v_actor, to_jsonb(OLD), to_jsonb(NEW));
    RETURN NEW;
  ELSE
    INSERT INTO audit_log (table_name, row_id, action, actor_id, new_data)
    VALUES (TG_TABLE_NAME, NEW.id, 'INSERT', v_actor, to_jsonb(NEW));
    RETURN NEW;
  END IF;
END $$;

CREATE TRIGGER audit_regulation  AFTER INSERT OR UPDATE OR DELETE ON regulation
  FOR EACH ROW EXECUTE FUNCTION audit_trigger();
CREATE TRIGGER audit_requirement AFTER INSERT OR UPDATE OR DELETE ON requirement
  FOR EACH ROW EXECUTE FUNCTION audit_trigger();
CREATE TRIGGER audit_artifact    AFTER INSERT OR UPDATE OR DELETE ON artifact
  FOR EACH ROW EXECUTE FUNCTION audit_trigger();
CREATE TRIGGER audit_mapping     AFTER INSERT OR UPDATE OR DELETE ON mapping
  FOR EACH ROW EXECUTE FUNCTION audit_trigger();

-- block edits/deletes on the audit trail itself
CREATE OR REPLACE FUNCTION audit_log_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'audit_log is append-only';
END $$;
CREATE TRIGGER audit_log_no_change BEFORE UPDATE OR DELETE ON audit_log
  FOR EACH ROW EXECUTE FUNCTION audit_log_immutable();

-- ---------------------------------------------------------------------
-- Handy view: coverage gaps (current requirements with no approved mapping)
-- ---------------------------------------------------------------------
CREATE VIEW v_requirement_coverage AS
SELECT r.id AS requirement_id,
       rg.citation,
       r.section,
       count(m.id) FILTER (WHERE m.status = 'approved') AS approved_mappings,
       count(m.id) FILTER (WHERE m.status = 'pending')  AS pending_mappings
FROM requirement r
JOIN regulation rg ON rg.id = r.regulation_id
LEFT JOIN mapping m ON m.requirement_id = r.id
WHERE r.is_current
GROUP BY r.id, rg.citation, r.section;

-- ---------------------------------------------------------------------
-- Seed regulators (edit feed_url once you confirm each source's endpoint)
-- ---------------------------------------------------------------------
INSERT INTO regulator (code, name, jurisdiction, website) VALUES
  ('RBI',   'Reserve Bank of India',                              'IN', 'https://www.rbi.org.in'),
  ('SEBI',  'Securities and Exchange Board of India',             'IN', 'https://www.sebi.gov.in'),
  ('IRDAI', 'Insurance Regulatory and Development Authority of India', 'IN', 'https://irdai.gov.in'),
  ('ECFR',  'Electronic Code of Federal Regulations',             'US', 'https://www.ecfr.gov');

-- =====================================================================
-- RegBridge — migration 002
--   * artifact.attributes  : structured content (rate table rows, rule logic)
--   * is_synthetic flags    : lets test data live beside real data and be
--                             removed with one script (900_remove_synthetic.sql)
--   * in_force_policy       : actual customer policies written on a product
--   * policy_artifact       : which form / rate / rule versions a policy uses
-- Run after 001_schema.sql.
-- =====================================================================

-- Structured content for artifacts (JSON): rate rows, rule conditions, etc.
ALTER TABLE artifact ADD COLUMN attributes jsonb NOT NULL DEFAULT '{}'::jsonb;
CREATE INDEX artifact_attributes_idx ON artifact USING gin (attributes);

-- Synthetic-data flags (default false = real data)
ALTER TABLE product     ADD COLUMN is_synthetic boolean NOT NULL DEFAULT false;
ALTER TABLE artifact    ADD COLUMN is_synthetic boolean NOT NULL DEFAULT false;
ALTER TABLE regulation  ADD COLUMN is_synthetic boolean NOT NULL DEFAULT false;
ALTER TABLE requirement ADD COLUMN is_synthetic boolean NOT NULL DEFAULT false;
ALTER TABLE mapping     ADD COLUMN is_synthetic boolean NOT NULL DEFAULT false;

-- ---------------------------------------------------------------------
-- In-force policies (a customer's policy — not the same thing as an
-- artifact of type 'policy', which is a policy *wording/template*)
-- ---------------------------------------------------------------------
CREATE TYPE policy_status AS ENUM ('in_force', 'cancelled', 'expired');

CREATE TABLE in_force_policy (
  id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  policy_number    text NOT NULL UNIQUE,
  product_id       uuid NOT NULL REFERENCES product(id) ON DELETE RESTRICT,
  insured_name     text NOT NULL,
  state            char(2) NOT NULL,
  effective_date   date NOT NULL,
  expiration_date  date NOT NULL,
  status           policy_status NOT NULL DEFAULT 'in_force',
  exposure         jsonb NOT NULL DEFAULT '{}'::jsonb,   -- vehicles / payroll / sales, rating inputs
  written_premium  numeric(12,2) NOT NULL CHECK (written_premium >= 0),
  is_synthetic     boolean NOT NULL DEFAULT false,
  created_at       timestamptz NOT NULL DEFAULT now(),
  updated_at       timestamptz NOT NULL DEFAULT now(),
  CHECK (expiration_date > effective_date)
);
CREATE INDEX in_force_policy_product_idx ON in_force_policy (product_id, effective_date);
CREATE INDEX in_force_policy_state_idx   ON in_force_policy (state);

CREATE TRIGGER in_force_policy_updated_at BEFORE UPDATE ON in_force_policy
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER audit_in_force_policy AFTER INSERT OR UPDATE OR DELETE ON in_force_policy
  FOR EACH ROW EXECUTE FUNCTION audit_trigger();

-- ---------------------------------------------------------------------
-- Which artifact versions each policy was issued with
-- ---------------------------------------------------------------------
CREATE TABLE policy_artifact (
  policy_id    uuid NOT NULL REFERENCES in_force_policy(id) ON DELETE CASCADE,
  artifact_id  uuid NOT NULL REFERENCES artifact(id)        ON DELETE RESTRICT,
  PRIMARY KEY (policy_id, artifact_id)
);
CREATE INDEX policy_artifact_artifact_idx ON policy_artifact (artifact_id);

-- Guard: the artifact must belong to the policy's product and be in force
-- on the policy's effective date (catches wrong-version links early).
CREATE OR REPLACE FUNCTION check_policy_artifact() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  p_product uuid; p_eff date;
  a_product uuid; a_valid daterange;
BEGIN
  SELECT product_id, effective_date INTO p_product, p_eff
    FROM in_force_policy WHERE id = NEW.policy_id;
  SELECT product_id, validity INTO a_product, a_valid
    FROM artifact WHERE id = NEW.artifact_id;
  IF a_product IS DISTINCT FROM p_product THEN
    RAISE EXCEPTION 'artifact % belongs to a different product than policy %',
      NEW.artifact_id, NEW.policy_id;
  END IF;
  IF NOT (a_valid @> p_eff) THEN
    RAISE EXCEPTION 'artifact % is not in force on the policy effective date %',
      NEW.artifact_id, p_eff;
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER policy_artifact_check BEFORE INSERT OR UPDATE ON policy_artifact
  FOR EACH ROW EXECUTE FUNCTION check_policy_artifact();