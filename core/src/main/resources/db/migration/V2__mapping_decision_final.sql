-- =====================================================================
-- RegBridge — Flyway V2: mapping decisions are final
-- Once a mapping is approved or rejected, its decision (status, reviewer,
-- review time, comment) can no longer change, including back to pending.
-- The service checks this first for a friendly 409; this trigger is the
-- safety net for bugs, scripts and manual SQL.
-- Only UPDATE is guarded: 900_remove_synthetic.sql still deletes mappings.
-- ERRCODE check_violation so it is reported like the table's CHECKs.
-- =====================================================================

CREATE FUNCTION mapping_decision_final() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF OLD.status <> 'pending'
     AND (NEW.status, NEW.reviewer_id, NEW.reviewed_at, NEW.comment)
         IS DISTINCT FROM
         (OLD.status, OLD.reviewer_id, OLD.reviewed_at, OLD.comment) THEN
    RAISE EXCEPTION 'mapping % is already % and its decision is final', OLD.id, OLD.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER mapping_decision_final BEFORE UPDATE ON mapping
  FOR EACH ROW EXECUTE FUNCTION mapping_decision_final();
