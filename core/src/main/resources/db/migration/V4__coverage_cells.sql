-- =====================================================================
-- RegBridge — Flyway V4: coverage per requirement x product, as of a date
-- Replaces v_requirement_coverage (one row per requirement, no product, no dates,
-- rejected mappings invisible; unused by the app) with a function, so the API and
-- psql (auditors) get exactly the same answer:   select * from coverage_cells('2026-10-10');
--
-- One row ("cell") per current requirement x product (synthetic only with synthetic),
-- for regulations in effect on p_as_of (effective_date <= p_as_of < repealed_date).
-- Only mappings from this requirement to this product's artifacts count; mappings to
-- superseded wording count for that old row only, never for the current one.
--
--   covered    at least one approved mapping to a version in force on p_as_of
--   pending    else at least one pending mapping to a version not expired on p_as_of
--   uncovered  else, with reason:
--     no_mappings                    nothing at all
--     approved_version_not_in_force  approved only for versions not in force (expired or later)
--     all_rejected                   only rejected mappings
--     only_expired_versions          only pending/rejected mappings to expired versions
-- "In force" = effective_date <= d < expiration_date (same half-open range as artifact.validity).
-- Applicability ("does not apply to this product") isn't recorded yet: every current
-- requirement is assumed to apply to every product.
-- =====================================================================

DROP VIEW v_requirement_coverage;

CREATE FUNCTION coverage_cells(p_as_of date)
RETURNS TABLE (
  requirement_id          uuid,
  regulation_id           uuid,
  citation                text,
  section                 text,
  product_id              uuid,
  product_code            text,
  is_synthetic            boolean,
  status                  text,
  reason                  text,
  approved_in_force       int,
  approved_other_versions int,
  pending                 int,
  rejected                int,
  covering_artifacts      text[],
  last_rejection_artifact text,
  last_rejection_comment  text,
  last_rejected_at        timestamptz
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
  )
  SELECT requirement_id, regulation_id, citation, section, product_id, product_code, is_synthetic,
         CASE WHEN approved_in_force > 0 THEN 'covered'
              WHEN pending > 0 THEN 'pending'
              ELSE 'uncovered' END,
         CASE WHEN approved_in_force > 0 OR pending > 0 THEN NULL
              WHEN total = 0 THEN 'no_mappings'
              WHEN approved_other_versions > 0 THEN 'approved_version_not_in_force'
              WHEN rejected > 0 AND rejected = total THEN 'all_rejected'
              ELSE 'only_expired_versions' END,
         approved_in_force, approved_other_versions, pending, rejected, covering_artifacts,
         last_rejection_artifact, last_rejection_comment, last_rejected_at
  FROM counted
$$;

COMMENT ON FUNCTION coverage_cells(date) IS
  'Coverage per current requirement x product as of a date (covered / pending / uncovered + reason). '
  'Computes every cell, then callers filter and page: fine for thousands of cells; a precomputed table '
  'may be needed for large real data.';
