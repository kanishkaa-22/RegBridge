-- =====================================================================
-- V9: authentication
-- * people log in with their email (unique, case-insensitive) and a BCrypt password; failed logins lock the
--   account for a while (failed_login_count, locked_until); an admin can force a password change
-- * the AI service authenticates with an API key: only a public key id and the SHA-256 of the secret are stored;
--   keys expire and can be revoked (once); two may be active at a time for rotation
-- * secrets never reach the audit log: audit_trigger now also drops password_hash and key_hash
-- * synthetic credentials (demo passwords, demo keys) are refused in a database that holds real data
-- * there is always at least one active admin (per data kind): the last one can't be demoted or deactivated
-- No grants here: the runtime role regbridge_app is created and granted outside migrations
-- (docs/db/runtime-role.sql), so the migrations also work where it doesn't exist.
-- =====================================================================

-- ---------------- people ----------------
-- (login name = email: already unique, case-insensitive, since V1's app_user_email_uq)
ALTER TABLE app_user
  ADD COLUMN password_hash        text,
  ADD COLUMN password_changed_at  timestamptz,
  ADD COLUMN must_change_password boolean NOT NULL DEFAULT false,
  ADD COLUMN failed_login_count   integer NOT NULL DEFAULT 0,
  ADD COLUMN locked_until         timestamptz,
  ADD CONSTRAINT app_user_failed_login_count CHECK (failed_login_count >= 0),
  -- BCrypt ($2a$/$2b$/$2y$), cost 10 to 31, 22 characters of salt + 31 of hash
  ADD CONSTRAINT app_user_password_bcrypt CHECK (password_hash IS NULL
      OR password_hash ~ '^\$2[aby]\$(1[0-9]|2[0-9]|3[01])\$[./A-Za-z0-9]{53}$'),
  -- a service account never logs in with a password (it uses an API key)
  ADD CONSTRAINT app_user_service_no_password CHECK (role <> 'service' OR password_hash IS NULL);

-- ---------------- service API keys ----------------
CREATE TABLE service_api_key (
  id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id      uuid NOT NULL REFERENCES app_user(id) ON DELETE RESTRICT,
  key_id       text NOT NULL UNIQUE CONSTRAINT service_api_key_id_format CHECK (key_id ~ '^[a-z0-9]{12}$'),
  key_hash     text NOT NULL CONSTRAINT service_api_key_hash_format CHECK (key_hash ~ '^[0-9a-f]{64}$'),
  label        text NOT NULL CONSTRAINT service_api_key_label CHECK (nullif(btrim(label), '') IS NOT NULL
                                                                     AND length(label) <= 100),
  created_by   uuid REFERENCES app_user(id),            -- the admin; NULL for the seed or a bootstrap key
  created_at   timestamptz NOT NULL DEFAULT now(),
  expires_at   timestamptz,
  revoked_at   timestamptz,
  revoked_by   uuid REFERENCES app_user(id),
  is_synthetic boolean NOT NULL DEFAULT false,
  CONSTRAINT service_api_key_expiry CHECK (expires_at IS NULL OR expires_at > created_at),
  CONSTRAINT service_api_key_revocation CHECK ((revoked_at IS NULL) = (revoked_by IS NULL))
);
CREATE INDEX service_api_key_user_idx ON service_api_key (user_id);

-- A key belongs to an active service account of the same data kind; the creator, if any, is an admin.
CREATE FUNCTION service_api_key_check() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  owner app_user;
  creator app_user;
BEGIN
  SELECT * INTO owner FROM app_user WHERE id = NEW.user_id;
  IF owner.role <> 'service' OR NOT owner.is_active THEN
    RAISE EXCEPTION 'service_api_key %: user % is not an active service account', NEW.id, NEW.user_id
      USING ERRCODE = 'check_violation';
  END IF;
  IF owner.is_synthetic <> NEW.is_synthetic THEN
    RAISE EXCEPTION 'service_api_key %: synthetic and real data cannot be mixed', NEW.id USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.created_by IS NOT NULL THEN
    SELECT * INTO creator FROM app_user WHERE id = NEW.created_by;
    IF creator.role <> 'admin' THEN
      RAISE EXCEPTION 'service_api_key %: only an admin creates API keys', NEW.id USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.revoked_at IS NOT NULL THEN
    RAISE EXCEPTION 'service_api_key %: a new key cannot be revoked already', NEW.id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER service_api_key_check BEFORE INSERT ON service_api_key
  FOR EACH ROW EXECUTE FUNCTION service_api_key_check();

-- Only the revocation may change, once, by an admin.
CREATE FUNCTION service_api_key_fixed() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF (NEW.id, NEW.user_id, NEW.key_id, NEW.key_hash, NEW.label, NEW.created_by, NEW.created_at, NEW.expires_at,
      NEW.is_synthetic)
     IS DISTINCT FROM
     (OLD.id, OLD.user_id, OLD.key_id, OLD.key_hash, OLD.label, OLD.created_by, OLD.created_at, OLD.expires_at,
      OLD.is_synthetic) THEN
    RAISE EXCEPTION 'service_api_key %: only the revocation can change', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.revoked_at IS NOT NULL THEN
    RAISE EXCEPTION 'service_api_key %: already revoked', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.revoked_by IS NOT NULL AND NOT EXISTS (SELECT 1 FROM app_user WHERE id = NEW.revoked_by AND role = 'admin') THEN
    RAISE EXCEPTION 'service_api_key %: only an admin revokes API keys', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER service_api_key_fixed BEFORE UPDATE ON service_api_key
  FOR EACH ROW EXECUTE FUNCTION service_api_key_fixed();

-- ---------------- synthetic credentials never in a real database ----------------
CREATE FUNCTION credential_data_kind_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  -- to_jsonb: PL/pgSQL would reject NEW.password_hash on service_api_key (no such column), even behind an OR
  IF NEW.is_synthetic AND nullif(current_setting('regbridge.data_kind', true), '') = 'real'
     AND (TG_TABLE_NAME = 'service_api_key' OR to_jsonb(NEW) ->> 'password_hash' IS NOT NULL) THEN
    RAISE EXCEPTION '%: synthetic credentials are not allowed in a database that holds real data', TG_TABLE_NAME
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER app_user_credential_data_kind BEFORE INSERT OR UPDATE OF password_hash, is_synthetic ON app_user
  FOR EACH ROW EXECUTE FUNCTION credential_data_kind_guard();
CREATE TRIGGER service_api_key_data_kind BEFORE INSERT ON service_api_key
  FOR EACH ROW EXECUTE FUNCTION credential_data_kind_guard();

-- ---------------- always an active admin ----------------
-- Demoting or deactivating the last active admin (of this data kind) is refused. Deletion is not guarded: the app
-- never deletes users (no DELETE grant), and the owner's 900_remove_synthetic.sql removes all synthetic users.
CREATE FUNCTION app_user_keep_an_admin() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF OLD.role = 'admin' AND OLD.is_active AND NOT (NEW.role = 'admin' AND NEW.is_active)
     AND NOT EXISTS (SELECT 1 FROM app_user u WHERE u.id <> OLD.id AND u.role = 'admin' AND u.is_active
                     AND u.is_synthetic = OLD.is_synthetic) THEN
    RAISE EXCEPTION 'app_user %: the last active admin cannot be demoted or deactivated', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER app_user_keep_an_admin BEFORE UPDATE OF role, is_active ON app_user
  FOR EACH ROW EXECUTE FUNCTION app_user_keep_an_admin();

-- ---------------- the audit log never holds secrets ----------------
-- As in V7 (search_tsv, file contents left out), plus password hashes and API key hashes.
CREATE OR REPLACE FUNCTION audit_trigger() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
  v_actor uuid  := nullif(current_setting('app.user_id', true), '')::uuid;
  v_old   jsonb := CASE WHEN TG_OP <> 'INSERT' THEN to_jsonb(OLD) - 'search_tsv' - 'content' - 'password_hash' - 'key_hash' END;
  v_new   jsonb := CASE WHEN TG_OP <> 'DELETE' THEN to_jsonb(NEW) - 'search_tsv' - 'content' - 'password_hash' - 'key_hash' END;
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

CREATE TRIGGER audit_service_api_key AFTER INSERT OR UPDATE OR DELETE ON service_api_key
  FOR EACH ROW EXECUTE FUNCTION audit_trigger();
