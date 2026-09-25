-- =====================================================================
-- RegBridge — remove ALL synthetic data (rows with is_synthetic = true)
-- Real data is untouched. Safe to run more than once.
-- Note: audit_log is append-only, so the audit rows for the synthetic
-- inserts/deletes stay (they are attributed to seed-bot@regbridge.local).
-- =====================================================================
\set ON_ERROR_STOP on
BEGIN;

DELETE FROM mapping
 WHERE is_synthetic
    OR artifact_id    IN (SELECT id FROM artifact    WHERE is_synthetic)
    OR requirement_id IN (SELECT id FROM requirement WHERE is_synthetic);

DELETE FROM in_force_policy WHERE is_synthetic;      -- cascades policy_artifact
DELETE FROM artifact        WHERE is_synthetic;
DELETE FROM product         WHERE is_synthetic;
DELETE FROM requirement     WHERE is_synthetic;
DELETE FROM regulation      WHERE is_synthetic;      -- cascades source_snapshot

COMMIT;

SELECT 'remaining synthetic rows' AS check,
       (SELECT count(*) FROM product         WHERE is_synthetic)
     + (SELECT count(*) FROM artifact        WHERE is_synthetic)
     + (SELECT count(*) FROM in_force_policy WHERE is_synthetic) AS n;
