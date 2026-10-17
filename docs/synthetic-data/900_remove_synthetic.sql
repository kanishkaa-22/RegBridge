-- =====================================================================
-- RegBridge — remove ALL synthetic data (rows with is_synthetic = true)
-- Real data is untouched. Safe to run more than once.
-- Order matters: foreign keys are ON DELETE RESTRICT, so children go first.
-- The mixing guards ensure synthetic rows only reference synthetic parents
-- and no real row references a synthetic one (except real users may appear
-- on synthetic mappings, which are deleted first).
-- Note: audit_log is append-only, so the audit rows for the synthetic
-- inserts and these deletes stay.
-- =====================================================================
\set ON_ERROR_STOP on
BEGIN;

DELETE FROM applicability_decision WHERE is_synthetic;   -- one statement, so withdrawals, carry-forwards and their sources go together
DELETE FROM mapping         WHERE is_synthetic;      -- one statement, so carried-forward mappings and their sources go together
DELETE FROM suggestion_run  WHERE is_synthetic;      -- after mapping (mappings point to their run)
DELETE FROM in_force_policy WHERE is_synthetic;      -- cascades policy_artifact
DELETE FROM artifact        WHERE is_synthetic;
DELETE FROM product         WHERE is_synthetic;
DELETE FROM import_item     WHERE is_synthetic;      -- before requirement (items point to matched/created requirements)
DELETE FROM requirement     WHERE is_synthetic;      -- one statement, so superseded/superseding pairs go together
DELETE FROM import_batch    WHERE is_synthetic;      -- after requirement (import_batch_id), before snapshot and document
DELETE FROM source_snapshot WHERE is_synthetic;      -- explicit: regulation no longer cascades to snapshots
DELETE FROM source_document WHERE is_synthetic;      -- after snapshots and batches that point to it
DELETE FROM regulation      WHERE is_synthetic;
DELETE FROM regulator       WHERE is_synthetic;
DELETE FROM service_api_key WHERE is_synthetic;      -- before app_user (keys belong to the AI service account)
DELETE FROM app_user        WHERE is_synthetic;

COMMIT;

SELECT 'remaining synthetic rows' AS check,
       (SELECT count(*) FROM app_user        WHERE is_synthetic)
     + (SELECT count(*) FROM regulator       WHERE is_synthetic)
     + (SELECT count(*) FROM regulation      WHERE is_synthetic)
     + (SELECT count(*) FROM source_snapshot WHERE is_synthetic)
     + (SELECT count(*) FROM requirement     WHERE is_synthetic)
     + (SELECT count(*) FROM product         WHERE is_synthetic)
     + (SELECT count(*) FROM artifact        WHERE is_synthetic)
     + (SELECT count(*) FROM in_force_policy WHERE is_synthetic)
     + (SELECT count(*) FROM mapping         WHERE is_synthetic)
     + (SELECT count(*) FROM applicability_decision WHERE is_synthetic)
     + (SELECT count(*) FROM source_document WHERE is_synthetic)
     + (SELECT count(*) FROM import_batch    WHERE is_synthetic)
     + (SELECT count(*) FROM import_item     WHERE is_synthetic)
     + (SELECT count(*) FROM suggestion_run  WHERE is_synthetic)
     + (SELECT count(*) FROM service_api_key WHERE is_synthetic) AS n;
