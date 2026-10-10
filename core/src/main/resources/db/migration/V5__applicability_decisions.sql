-- =====================================================================
-- RegBridge — Flyway V5: applicability decisions ("requirement does not apply to product")
-- * not_applicable: a reviewer proposes, a different reviewer confirms or rejects (maker-checker)
-- * withdrawal: a later record superseding a confirmed not_applicable, with its own maker-checker
-- * a decision belongs to one requirement version: new wording needs reassessment
-- * one active decision per requirement x product (pending, or confirmed and not withdrawn);
--   after a rejection the pair may be proposed again (a new record)
-- * decisions are final once confirmed or rejected; reason and links never change
-- * coverage_cells: a confirmed, not-withdrawn decision makes a cell 'not_applicable' (it wins over
--   everything; has_approved_mappings flags the contradiction). Decisions apply regardless of
--   as_of: the report reflects current knowledge, as_of only selects artifacts and regulations.
-- The service checks everything first; these are safety nets. Audited like every table.
-- =====================================================================

CREATE TYPE applicability_kind   AS ENUM ('not_applicable', 'withdrawal');
CREATE TYPE applicability_status AS ENUM ('pending', 'confirmed', 'rejected');

CREATE TABLE applicability_decision (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  requirement_id  uuid NOT NULL REFERENCES requirement(id) ON DELETE RESTRICT,
  product_id      uuid NOT NULL REFERENCES product(id)     ON DELETE RESTRICT,
  kind            applicability_kind NOT NULL,
  supersedes_id   uuid REFERENCES applicability_decision(id) ON DELETE RESTRICT,
  reason          text NOT NULL CHECK (nullif(btrim(reason), '') IS NOT NULL),
  status          applicability_status NOT NULL DEFAULT 'pending',
  created_by      uuid NOT NULL REFERENCES app_user(id),
  reviewer_id     uuid REFERENCES app_user(id),
  reviewed_at     timestamptz,
  review_comment  text,
  is_synthetic    boolean NOT NULL DEFAULT false,
  created_at      timestamptz NOT NULL DEFAULT now(),
  updated_at      timestamptz NOT NULL DEFAULT now(),
  -- a withdrawal always names what it withdraws; a not_applicable never does
  CONSTRAINT applicability_withdrawal_target CHECK ((kind = 'withdrawal') = (supersedes_id IS NOT NULL)),
  -- a decision says who made it and when; a rejection says why
  CONSTRAINT applicability_decided_by CHECK (status = 'pending' OR (reviewer_id IS NOT NULL AND reviewed_at IS NOT NULL)),
  CONSTRAINT applicability_rejection_comment CHECK (status <> 'rejected' OR nullif(btrim(review_comment), '') IS NOT NULL),
  -- maker-checker: the proposer never decides
  CONSTRAINT applicability_maker_checker CHECK (reviewer_id IS NULL OR reviewer_id <> created_by)
);
CREATE INDEX applicability_pair_idx ON applicability_decision (requirement_id, product_id);
-- at most one pending or confirmed withdrawal per decision
CREATE UNIQUE INDEX applicability_one_withdrawal
  ON applicability_decision (supersedes_id) WHERE status <> 'rejected';

-- INSERT: synthetic consistency, one active decision per pair (serialized per pair), valid withdrawal target
CREATE FUNCTION applicability_check() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  r_syn boolean;
  p_syn boolean;
  target applicability_decision;
BEGIN
  -- Serialize inserts for the same requirement x product until commit/rollback, so two concurrent
  -- proposals can't both pass the "no active decision" check below.
  PERFORM pg_advisory_xact_lock(hashtextextended(NEW.requirement_id::text || '/' || NEW.product_id::text, 0));

  SELECT is_synthetic INTO r_syn FROM requirement WHERE id = NEW.requirement_id;
  SELECT is_synthetic INTO p_syn FROM product     WHERE id = NEW.product_id;
  IF r_syn IS DISTINCT FROM NEW.is_synthetic OR p_syn IS DISTINCT FROM NEW.is_synthetic THEN
    RAISE EXCEPTION 'applicability %: requirement, product and decision must all be synthetic or all real', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT NEW.is_synthetic AND EXISTS (
       SELECT 1 FROM app_user WHERE id IN (NEW.created_by, NEW.reviewer_id) AND is_synthetic) THEN
    RAISE EXCEPTION 'applicability %: a real decision cannot reference a synthetic user', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;

  IF NEW.kind = 'not_applicable' THEN
    IF EXISTS (
         SELECT 1 FROM applicability_decision d
         WHERE d.requirement_id = NEW.requirement_id AND d.product_id = NEW.product_id
           AND d.kind = 'not_applicable' AND d.status IN ('pending', 'confirmed')
           AND NOT EXISTS (SELECT 1 FROM applicability_decision w
                           WHERE w.supersedes_id = d.id AND w.status = 'confirmed')) THEN
      RAISE EXCEPTION 'requirement % x product % already has an active applicability decision',
        NEW.requirement_id, NEW.product_id USING ERRCODE = 'unique_violation';
    END IF;
  ELSE
    SELECT * INTO target FROM applicability_decision WHERE id = NEW.supersedes_id;
    IF target.id IS NULL OR target.kind <> 'not_applicable' OR target.status <> 'confirmed'
       OR target.requirement_id <> NEW.requirement_id OR target.product_id <> NEW.product_id THEN
      RAISE EXCEPTION 'withdrawal % must supersede a confirmed not_applicable decision for the same pair', NEW.id
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END $$;

-- UPDATE: only the decision columns may change, and only while pending (decisions are final)
CREATE FUNCTION applicability_decision_final() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF (to_jsonb(NEW) - 'status' - 'reviewer_id' - 'reviewed_at' - 'review_comment' - 'updated_at')
     IS DISTINCT FROM
     (to_jsonb(OLD) - 'status' - 'reviewer_id' - 'reviewed_at' - 'review_comment' - 'updated_at') THEN
    RAISE EXCEPTION 'applicability decision %: only the decision can change', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'pending' AND (to_jsonb(NEW) - 'updated_at') IS DISTINCT FROM (to_jsonb(OLD) - 'updated_at') THEN
    RAISE EXCEPTION 'applicability decision % is already % and its decision is final', OLD.id, OLD.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER applicability_check          BEFORE INSERT ON applicability_decision
  FOR EACH ROW EXECUTE FUNCTION applicability_check();
CREATE TRIGGER applicability_decision_final BEFORE UPDATE ON applicability_decision
  FOR EACH ROW EXECUTE FUNCTION applicability_decision_final();
CREATE TRIGGER applicability_updated_at     BEFORE UPDATE ON applicability_decision
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER audit_applicability_decision AFTER INSERT OR UPDATE OR DELETE ON applicability_decision
  FOR EACH ROW EXECUTE FUNCTION audit_trigger();

-- ---------------------------------------------------------------------
-- coverage_cells: the V4 rules, plus applicability. The return type changes, so drop and recreate.
--   status / reason          the reported result: 'not_applicable' (confirmed, not withdrawn) wins
--   status_if_applicable /   what the cell would be without the decision (the V4 rule), so a
--   reason_if_applicable     reviewer can see what a not-applicable cell would otherwise be
--   has_approved_mappings    any approved mapping for the pair (any version): with not_applicable,
--                            this flags a contradiction to clean up
--   applicability            'not_applicable' (confirmed) | 'under_review' (pending proposal) | 'assumed'
-- ---------------------------------------------------------------------
DROP FUNCTION coverage_cells(date);

CREATE FUNCTION coverage_cells(p_as_of date)
RETURNS TABLE (
  requirement_id                 uuid,
  regulation_id                  uuid,
  citation                       text,
  section                        text,
  product_id                     uuid,
  product_code                   text,
  is_synthetic                   boolean,
  status                         text,
  reason                         text,
  approved_in_force              int,
  approved_other_versions        int,
  pending                        int,
  rejected                       int,
  covering_artifacts             text[],
  last_rejection_artifact        text,
  last_rejection_comment         text,
  last_rejected_at               timestamptz,
  status_if_applicable           text,
  reason_if_applicable           text,
  has_approved_mappings          boolean,
  applicability                  text,
  applicability_decision_id      uuid,
  applicability_reason           text,
  applicability_decided_by       text,
  applicability_decided_at       timestamptz
)
LANGUAGE sql STABLE AS $$
  WITH cells AS (
    SELECT r.id AS requirement_id, g.id AS regulation_id, g.citation, r.section,
           p.id AS product_id, p.code AS product_code, r.is_synthetic
    FROM requirement r
    JOIN regulation g ON g.id = r.regulation_id
    JOIN product p ON p.is_synthetic = r.is_synthetic
    WHERE r.is_current
      AND (g.effective_date IS NULL OR g.effective_date <= p_as_of)
      AND (g.repealed_date IS NULL OR g.repealed_date > p_as_of)
  ),
  facts AS (
    SELECT m.requirement_id, a.product_id, m.status, m.comment, m.reviewed_at,
           a.artifact_code || ' v' || a.version AS artifact_label,
           (a.effective_date <= p_as_of AND (a.expiration_date IS NULL OR a.expiration_date > p_as_of)) AS in_force,
           (a.expiration_date IS NULL OR a.expiration_date > p_as_of) AS not_expired
    FROM mapping m
    JOIN artifact a ON a.id = m.artifact_id
  ),
  counted AS (
    SELECT c.*,
           count(f.status) FILTER (WHERE f.status = 'approved' AND f.in_force)::int     AS approved_in_force,
           count(f.status) FILTER (WHERE f.status = 'approved' AND NOT f.in_force)::int AS approved_other_versions,
           count(f.status) FILTER (WHERE f.status = 'pending' AND f.not_expired)::int   AS pending,
           count(f.status) FILTER (WHERE f.status = 'rejected')::int                    AS rejected,
           count(f.status)::int                                                         AS total,
           coalesce(array_agg(f.artifact_label ORDER BY f.artifact_label)
                    FILTER (WHERE f.status = 'approved' AND f.in_force), '{}')          AS covering_artifacts,
           (array_agg(f.artifact_label ORDER BY f.reviewed_at DESC) FILTER (WHERE f.status = 'rejected'))[1]
                                                                                        AS last_rejection_artifact,
           (array_agg(f.comment ORDER BY f.reviewed_at DESC) FILTER (WHERE f.status = 'rejected'))[1]
                                                                                        AS last_rejection_comment,
           max(f.reviewed_at) FILTER (WHERE f.status = 'rejected')                      AS last_rejected_at
    FROM cells c
    LEFT JOIN facts f ON f.requirement_id = c.requirement_id AND f.product_id = c.product_id
    GROUP BY c.requirement_id, c.regulation_id, c.citation, c.section, c.product_id, c.product_code, c.is_synthetic
  ),
  classified AS (
    SELECT counted.*,
           CASE WHEN approved_in_force > 0 THEN 'covered'
                WHEN pending > 0 THEN 'pending'
                ELSE 'uncovered' END AS computed_status,
           CASE WHEN approved_in_force > 0 OR pending > 0 THEN NULL
                WHEN total = 0 THEN 'no_mappings'
                WHEN approved_other_versions > 0 THEN 'approved_version_not_in_force'
                WHEN rejected > 0 AND rejected = total THEN 'all_rejected'
                ELSE 'only_expired_versions' END AS computed_reason
    FROM counted
  ),
  active AS (   -- at most one per pair (V5 trigger): pending, or confirmed and not withdrawn
    SELECT d.requirement_id, d.product_id, d.id, d.status, d.reason, u.display_name AS decided_by, d.reviewed_at
    FROM applicability_decision d
    LEFT JOIN app_user u ON u.id = d.reviewer_id
    WHERE d.kind = 'not_applicable' AND d.status IN ('pending', 'confirmed')
      AND NOT EXISTS (SELECT 1 FROM applicability_decision w
                      WHERE w.supersedes_id = d.id AND w.status = 'confirmed')
  )
  SELECT k.requirement_id, k.regulation_id, k.citation, k.section, k.product_id, k.product_code, k.is_synthetic,
         CASE WHEN a.status = 'confirmed' THEN 'not_applicable' ELSE k.computed_status END,
         CASE WHEN a.status = 'confirmed' THEN NULL ELSE k.computed_reason END,
         k.approved_in_force, k.approved_other_versions, k.pending, k.rejected, k.covering_artifacts,
         k.last_rejection_artifact, k.last_rejection_comment, k.last_rejected_at,
         k.computed_status, k.computed_reason,
         (k.approved_in_force + k.approved_other_versions) > 0,
         CASE a.status WHEN 'confirmed' THEN 'not_applicable' WHEN 'pending' THEN 'under_review' ELSE 'assumed' END,
         a.id, a.reason, a.decided_by, a.reviewed_at
  FROM classified k
  LEFT JOIN active a ON a.requirement_id = k.requirement_id AND a.product_id = k.product_id
$$;

COMMENT ON FUNCTION coverage_cells(date) IS
  'Coverage per current requirement x product as of a date (covered / pending / uncovered + reason, or '
  'not_applicable from a confirmed applicability decision). Applicability reflects current knowledge, '
  'regardless of as_of. Computes every cell, then callers filter and page: fine for thousands of cells.';
