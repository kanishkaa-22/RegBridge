-- =====================================================================
-- RegBridge - Flyway V10: how long a reviewer looked at a mapping before deciding it
-- mapping.review_seconds: the visible time (in whole seconds) between opening the mapping's detail page and the
-- approve / reject click, as reported by the reviewer's browser. Optional: decisions from the queue list, from
-- older clients, or with an implausible value carry none. It never affects the decision itself.
-- * 1 to 3600 seconds (the service drops anything else to NULL before it gets here; this CHECK is the safety net)
-- * only on a decided mapping, and set only by the update that decides it: fixed afterwards (like the decision,
--   V2), so a duration can't be added to or changed on an earlier decision
-- Indicative, not tamper-proof: the browser measures it (docs/limitations-and-next-steps.md).
-- =====================================================================

ALTER TABLE mapping ADD COLUMN review_seconds integer;

ALTER TABLE mapping
  ADD CONSTRAINT mapping_review_seconds_range CHECK (review_seconds IS NULL OR review_seconds BETWEEN 1 AND 3600),
  ADD CONSTRAINT mapping_review_seconds_decided CHECK (review_seconds IS NULL OR status <> 'pending');

CREATE FUNCTION mapping_review_seconds_with_decision() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.review_seconds IS DISTINCT FROM OLD.review_seconds
     AND NOT (OLD.status = 'pending' AND NEW.status <> 'pending') THEN
    RAISE EXCEPTION 'mapping %: review_seconds is set only by the update that decides the mapping', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER mapping_review_seconds_with_decision BEFORE UPDATE ON mapping
  FOR EACH ROW EXECUTE FUNCTION mapping_review_seconds_with_decision();
