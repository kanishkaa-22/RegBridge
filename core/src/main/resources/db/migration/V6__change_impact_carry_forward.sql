-- =====================================================================
-- RegBridge — Flyway V6: change impact and carry forward
-- * mapping.carried_forward_from + origin 'carried_forward': a reviewer proposes an approved mapping
--   again on the newest wording and/or the newest artifact version, with a link to the old one.
--   The new mapping is pending and goes through maker-checker like any other.
-- * applicability_decision.carried_forward_from: the same for a confirmed not-applicable decision
--   (newest wording only; the reason is written anew).
-- * change_impacts(today, due_soon_days): what needs reassessment after a requirement was superseded
--   or an artifact got a new version, computed on demand (nothing to keep in sync).
-- The service checks everything first; these are safety nets. Links can't change after insert.
-- Note: PostgreSQL can't use an enum value added in the same transaction, so the CHECKs compare
-- origin::text.
-- =====================================================================

ALTER TYPE mapping_origin ADD VALUE 'carried_forward';

-- ---------------------------------------------------------------------
-- helper: is p_newer the same requirement as p_older, or a later wording of it?
-- (walks supersedes_id back from p_newer; a wording chain is short)
-- ---------------------------------------------------------------------
CREATE FUNCTION requirement_is_same_or_newer(p_newer uuid, p_older uuid) RETURNS boolean
LANGUAGE sql STABLE AS $$
  WITH RECURSIVE back AS (
    SELECT id, supersedes_id, 0 AS step FROM requirement WHERE id = p_newer
    UNION ALL
    SELECT r.id, r.supersedes_id, b.step + 1
    FROM requirement r JOIN back b ON r.id = b.supersedes_id
    WHERE b.step < 1000
  )
  SELECT EXISTS (SELECT 1 FROM back WHERE id = p_older)
$$;

-- ---------------------------------------------------------------------
-- mapping: the carry-forward link
-- ---------------------------------------------------------------------
ALTER TABLE mapping
  ADD COLUMN carried_forward_from uuid REFERENCES mapping(id) ON DELETE RESTRICT,
  ADD CONSTRAINT mapping_carry_forward_not_self CHECK (carried_forward_from <> id),
  -- the origin and the link always go together
  ADD CONSTRAINT mapping_carry_forward_origin CHECK ((origin::text = 'carried_forward') = (carried_forward_from IS NOT NULL)),
  -- like a manual mapping, a carried-forward one names the reviewer who proposed it (maker-checker relies on it)
  ADD CONSTRAINT mapping_carry_forward_needs_creator CHECK (origin::text <> 'carried_forward' OR created_by IS NOT NULL);
CREATE INDEX mapping_carried_forward_from_idx ON mapping (carried_forward_from);

-- INSERT: the source is approved, and the new mapping is the same artifact family on the same or a
-- newer wording, with something newer (wording or version)
CREATE FUNCTION mapping_carry_forward_check() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  src mapping;
  src_art artifact;
  new_art artifact;
BEGIN
  IF NEW.carried_forward_from IS NULL THEN
    RETURN NEW;
  END IF;
  SELECT * INTO src FROM mapping WHERE id = NEW.carried_forward_from;
  IF src.status <> 'approved' THEN
    RAISE EXCEPTION 'mapping %: only an approved mapping can be carried forward (source % is %)',
      NEW.id, src.id, src.status USING ERRCODE = 'check_violation';
  END IF;
  SELECT * INTO src_art FROM artifact WHERE id = src.artifact_id;
  SELECT * INTO new_art FROM artifact WHERE id = NEW.artifact_id;
  IF new_art.product_id <> src_art.product_id OR new_art.type <> src_art.type
     OR new_art.artifact_code <> src_art.artifact_code OR new_art.version < src_art.version THEN
    RAISE EXCEPTION 'mapping %: a carried-forward mapping must use the same or a newer version of artifact %',
      NEW.id, src_art.artifact_code USING ERRCODE = 'check_violation';
  END IF;
  IF NOT requirement_is_same_or_newer(NEW.requirement_id, src.requirement_id) THEN
    RAISE EXCEPTION 'mapping %: a carried-forward mapping must use the same or a newer wording of the requirement',
      NEW.id USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.requirement_id = src.requirement_id AND NEW.artifact_id = src.artifact_id THEN
    RAISE EXCEPTION 'mapping %: nothing newer to carry forward to', NEW.id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE FUNCTION mapping_carry_forward_fixed() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.carried_forward_from IS DISTINCT FROM OLD.carried_forward_from THEN
    RAISE EXCEPTION 'mapping %: carried_forward_from cannot be changed after insert', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER mapping_carry_forward_check BEFORE INSERT ON mapping
  FOR EACH ROW EXECUTE FUNCTION mapping_carry_forward_check();
CREATE TRIGGER mapping_carry_forward_fixed BEFORE UPDATE OF carried_forward_from ON mapping
  FOR EACH ROW EXECUTE FUNCTION mapping_carry_forward_fixed();

-- ---------------------------------------------------------------------
-- applicability_decision: the carry-forward link (the V5 decision_final trigger compares whole rows,
-- so this column is already fixed after insert)
-- ---------------------------------------------------------------------
ALTER TABLE applicability_decision
  ADD COLUMN carried_forward_from uuid REFERENCES applicability_decision(id) ON DELETE RESTRICT,
  ADD CONSTRAINT applicability_carry_forward_kind CHECK (carried_forward_from IS NULL OR kind = 'not_applicable');
CREATE INDEX applicability_carried_forward_from_idx ON applicability_decision (carried_forward_from);

-- V5's insert checks, plus: a carry forward comes from a confirmed, not withdrawn not_applicable decision
-- for the same product on an older wording of the same requirement
CREATE OR REPLACE FUNCTION applicability_check() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  r_syn boolean;
  p_syn boolean;
  target applicability_decision;
  src applicability_decision;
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
    IF NEW.carried_forward_from IS NOT NULL THEN
      SELECT * INTO src FROM applicability_decision WHERE id = NEW.carried_forward_from;
      IF src.kind <> 'not_applicable' OR src.status <> 'confirmed' OR src.product_id <> NEW.product_id
         OR EXISTS (SELECT 1 FROM applicability_decision w WHERE w.supersedes_id = src.id AND w.status = 'confirmed')
         OR src.requirement_id = NEW.requirement_id
         OR NOT requirement_is_same_or_newer(NEW.requirement_id, src.requirement_id) THEN
        RAISE EXCEPTION 'applicability %: a carry forward must come from a confirmed, not withdrawn decision '
          'for the same product on an older wording of the requirement', NEW.id USING ERRCODE = 'check_violation';
      END IF;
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

-- ---------------------------------------------------------------------
-- change_impacts(today, due_soon_days): one row per item that needs reassessment
--   requirement_superseded  an approved mapping (one per current requirement x artifact family, from
--                           the newest old wording) or a confirmed, not withdrawn not-applicable decision
--                           (one per current requirement x product) on wording that has been replaced
--   artifact_new_version    an approved mapping on current wording to a version older than the family's
--                           newest non-expired version (future versions included); per requirement x
--                           family only the highest approved older version
-- progress on the new version: not_applicable (confirmed decision for the product) > approved / rejected
-- mapping > pending (mapping or not-applicable proposal) > none. For a not-applicable source, only an
-- approved mapping or a decided not-applicable decision count. resolved = not_applicable/approved/rejected.
-- urgency: requirement items are overdue (the old wording no longer applies); artifact items by the old
-- version's expiration: overdue (expired), due_soon (within due_soon_days), upcoming, no_end_date.
-- ---------------------------------------------------------------------
CREATE FUNCTION change_impacts(p_today date, p_due_soon_days int)
RETURNS TABLE (
  item_id                   uuid,
  source_kind               text,
  impact_type               text,
  regulation_id             uuid,
  citation                  text,
  product_id                uuid,
  product_code              text,
  old_requirement_id        uuid,
  old_section               text,
  new_requirement_id        uuid,
  new_section               text,
  old_text                  text,
  new_text                  text,
  source_artifact_id        uuid,
  source_artifact_type      text,
  source_artifact_code      text,
  source_artifact_version   int,
  source_expiration_date    date,
  target_artifact_id        uuid,
  target_artifact_version   int,
  target_effective_date     date,
  source_reviewed_by        text,
  source_reviewed_at        timestamptz,
  progress                  text,
  state                     text,
  decision_mapping_id       uuid,
  decision_applicability_id uuid,
  carried_forward           boolean,
  urgency                   text,
  change_date               date,
  is_synthetic              boolean
)
LANGUAGE sql STABLE AS $$
  WITH RECURSIVE chain AS (   -- every wording with the current wording of its requirement (depth 0 = current)
    SELECT r.id AS current_id, r.id AS requirement_id, 0 AS depth
    FROM requirement r WHERE r.is_current
    UNION ALL
    SELECT c.current_id, r.supersedes_id, c.depth + 1
    FROM chain c JOIN requirement r ON r.id = c.requirement_id
    WHERE r.supersedes_id IS NOT NULL AND c.depth < 1000
  ),
  newest AS (   -- per artifact family: the newest version that hasn't expired (future versions included)
    SELECT DISTINCT ON (a.product_id, a.type, a.artifact_code)
           a.product_id, a.type, a.artifact_code, a.id AS target_id, a.version AS target_version
    FROM artifact a
    WHERE a.expiration_date IS NULL OR a.expiration_date > p_today
    ORDER BY a.product_id, a.type, a.artifact_code, a.version DESC
  ),
  approved AS (
    SELECT m.id, m.requirement_id, m.artifact_id, m.reviewer_id, m.reviewed_at, m.is_synthetic,
           c.current_id, c.depth, a.product_id, a.type, a.artifact_code, a.version
    FROM mapping m
    JOIN chain c ON c.requirement_id = m.requirement_id
    JOIN artifact a ON a.id = m.artifact_id
    WHERE m.status = 'approved'
  ),
  items AS (
    SELECT * FROM (   -- approved mappings on old wording: the newest old wording per requirement x family
      SELECT DISTINCT ON (ap.current_id, ap.product_id, ap.type, ap.artifact_code)
             'mapping'::text AS source_kind, 'requirement_superseded'::text AS impact_type,
             ap.id AS source_id, ap.current_id, ap.requirement_id AS old_requirement_id, ap.product_id,
             ap.artifact_id AS source_artifact_id, n.target_id AS target_artifact_id,
             ap.type, ap.artifact_code, ap.reviewer_id, ap.reviewed_at, ap.is_synthetic
      FROM approved ap
      LEFT JOIN newest n ON n.product_id = ap.product_id AND n.type = ap.type AND n.artifact_code = ap.artifact_code
      WHERE ap.depth > 0
      ORDER BY ap.current_id, ap.product_id, ap.type, ap.artifact_code, ap.depth, ap.version DESC
    ) w
    UNION ALL
    SELECT * FROM (   -- approved mappings on current wording to a version older than the newest
      SELECT DISTINCT ON (ap.requirement_id, ap.product_id, ap.type, ap.artifact_code)
             'mapping'::text, 'artifact_new_version'::text,
             ap.id, ap.current_id, ap.requirement_id, ap.product_id,
             ap.artifact_id, n.target_id,
             ap.type, ap.artifact_code, ap.reviewer_id, ap.reviewed_at, ap.is_synthetic
      FROM approved ap
      JOIN newest n ON n.product_id = ap.product_id AND n.type = ap.type AND n.artifact_code = ap.artifact_code
      WHERE ap.depth = 0 AND ap.version < n.target_version
      ORDER BY ap.requirement_id, ap.product_id, ap.type, ap.artifact_code, ap.version DESC
    ) v
    UNION ALL
    SELECT * FROM (   -- confirmed, not withdrawn not-applicable decisions on old wording
      SELECT DISTINCT ON (c.current_id, d.product_id)
             'applicability'::text, 'requirement_superseded'::text,
             d.id, c.current_id, d.requirement_id, d.product_id,
             NULL::uuid, NULL::uuid,
             NULL::artifact_type, NULL::text, d.reviewer_id, d.reviewed_at, d.is_synthetic
      FROM applicability_decision d
      JOIN chain c ON c.requirement_id = d.requirement_id
      WHERE d.kind = 'not_applicable' AND d.status = 'confirmed' AND c.depth > 0
        AND NOT EXISTS (SELECT 1 FROM applicability_decision w WHERE w.supersedes_id = d.id AND w.status = 'confirmed')
      ORDER BY c.current_id, d.product_id, c.depth
    ) na
  ),
  judged AS (
    SELECT i.*, bm.id AS bm_id, bm.status::text AS bm_status, bm.carried_forward_from AS bm_from,
           nd.id AS nd_id, nd.status::text AS nd_status, nd.carried_forward_from AS nd_from
    FROM items i
    -- the best mapping on the new version: approved > rejected > pending, then the highest version
    LEFT JOIN LATERAL (
      SELECT m.id, m.status, m.carried_forward_from
      FROM mapping m JOIN artifact a ON a.id = m.artifact_id
      WHERE m.requirement_id = i.current_id AND a.product_id = i.product_id
        AND CASE WHEN i.source_kind = 'applicability' THEN m.status = 'approved'
                 WHEN i.impact_type = 'artifact_new_version' THEN m.artifact_id = i.target_artifact_id
                 ELSE a.type = i.type AND a.artifact_code = i.artifact_code END
      ORDER BY CASE m.status WHEN 'approved' THEN 0 WHEN 'rejected' THEN 1 ELSE 2 END, a.version DESC, m.id
      LIMIT 1
    ) bm ON true
    -- the latest not-applicable decision for the new wording x product (a withdrawn one no longer counts)
    LEFT JOIN LATERAL (
      SELECT d.id, d.status, d.carried_forward_from
      FROM applicability_decision d
      WHERE d.kind = 'not_applicable' AND d.requirement_id = i.current_id AND d.product_id = i.product_id
        AND NOT EXISTS (SELECT 1 FROM applicability_decision w WHERE w.supersedes_id = d.id AND w.status = 'confirmed')
      ORDER BY d.created_at DESC, d.id DESC
      LIMIT 1
    ) nd ON true
  ),
  progressed AS (
    SELECT j.*,
           CASE WHEN j.nd_status = 'confirmed' THEN 'not_applicable'
                WHEN j.bm_status IN ('approved', 'rejected') THEN j.bm_status
                WHEN j.source_kind = 'applicability' AND j.nd_status = 'rejected' THEN 'rejected'
                WHEN j.bm_status = 'pending' OR j.nd_status = 'pending' THEN 'pending'
                ELSE 'none' END AS progress
    FROM judged j
  )
  SELECT p.source_id, p.source_kind, p.impact_type,
         g.id, g.citation, pr.id, pr.code,
         p.old_requirement_id, oldr.section, p.current_id, cur.section,
         CASE WHEN p.impact_type = 'requirement_superseded' THEN oldr.verbatim_text END,
         CASE WHEN p.impact_type = 'requirement_superseded' THEN cur.verbatim_text END,
         sa.id, sa.type::text, sa.artifact_code, sa.version, sa.expiration_date,
         ta.id, ta.version, ta.effective_date,
         u.display_name, p.reviewed_at,
         p.progress,
         CASE WHEN p.progress IN ('not_applicable', 'approved', 'rejected') THEN 'resolved' ELSE 'open' END,
         -- the record that decides (or is pending on) the new version: a mapping or a not-applicable decision
         CASE WHEN p.progress = 'approved'
                OR (p.progress = 'rejected' AND p.source_kind = 'mapping')
                OR (p.progress = 'pending' AND p.bm_status = 'pending') THEN p.bm_id END,
         CASE WHEN p.progress = 'not_applicable'
                OR (p.progress = 'rejected' AND p.source_kind = 'applicability')
                OR (p.progress = 'pending' AND p.bm_status IS DISTINCT FROM 'pending') THEN p.nd_id END,
         (p.bm_from = p.source_id OR p.nd_from = p.source_id) IS TRUE,
         CASE WHEN p.impact_type = 'requirement_superseded' THEN 'overdue'
              WHEN sa.expiration_date IS NULL THEN 'no_end_date'
              WHEN sa.expiration_date <= p_today THEN 'overdue'
              WHEN sa.expiration_date <= p_today + p_due_soon_days THEN 'due_soon'
              ELSE 'upcoming' END,
         CASE WHEN p.impact_type = 'requirement_superseded'
                   THEN (cur.retrieval_date AT TIME ZONE 'Asia/Kolkata')::date
              ELSE coalesce(sa.expiration_date, ta.effective_date) END,
         p.is_synthetic
  FROM progressed p
  JOIN requirement cur ON cur.id = p.current_id
  JOIN requirement oldr ON oldr.id = p.old_requirement_id
  JOIN regulation g ON g.id = cur.regulation_id
  JOIN product pr ON pr.id = p.product_id
  LEFT JOIN artifact sa ON sa.id = p.source_artifact_id
  LEFT JOIN artifact ta ON ta.id = p.target_artifact_id
  LEFT JOIN app_user u ON u.id = p.reviewer_id
$$;

COMMENT ON FUNCTION change_impacts(date, int) IS
  'Items needing reassessment after a requirement was superseded or an artifact got a new version, with '
  'progress on the new version (none / pending / approved / rejected / not_applicable) and urgency. '
  'Computed on demand from mappings and applicability decisions; callers filter and page.';
