-- =====================================================================
-- The application's runtime database role: regbridge_app.
-- Run as a superuser (e.g. postgres), once per database, and again after any migration you are unsure about (it is
-- idempotent). The app connects as regbridge_app; Flyway keeps running as the owner (regbridge_owner).
--
--   psql -U postgres -d regbridge_dev -v owner=regbridge_owner -f docs/db/runtime-role.sql
--   psql -U postgres -d regbridge     -v owner=regbridge_owner -f docs/db/runtime-role.sql
--   psql -U postgres -c "\password regbridge_app"          (once; the password never goes into a file)
--
-- What regbridge_app can do: read, insert and update the application's tables. What it cannot do: DELETE (the app
-- never deletes), TRUNCATE (would skip the audit triggers), any DDL (no CREATE on the schema, owns nothing),
-- change audit_log (SELECT and INSERT only: append-only), write flyway_schema_history (SELECT only).
-- Tables created later by the owner get the same rights automatically (ALTER DEFAULT PRIVILEGES); a migration that
-- creates another append-only table must revoke UPDATE on it itself (CLAUDE.md).
-- =====================================================================
\set ON_ERROR_STOP on

DO $$
BEGIN
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'regbridge_app') THEN
    CREATE ROLE regbridge_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS;
  END IF;
END $$;

DO $$
BEGIN
  EXECUTE format('GRANT CONNECT ON DATABASE %I TO regbridge_app', current_database());
END $$;

-- the schema: use it, never create in it
GRANT USAGE ON SCHEMA public TO regbridge_app;
REVOKE CREATE ON SCHEMA public FROM regbridge_app;

-- existing tables: read, insert, update; nothing else
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM regbridge_app;
GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA public TO regbridge_app;
DO $$
BEGIN
  -- (conditional: a database that was never migrated has neither table yet)
  IF to_regclass('public.audit_log') IS NOT NULL THEN
    REVOKE UPDATE ON audit_log FROM regbridge_app;
  END IF;
  IF to_regclass('public.flyway_schema_history') IS NOT NULL THEN
    REVOKE INSERT, UPDATE ON flyway_schema_history FROM regbridge_app;
  END IF;
  -- append-only tables created by later migrations (each migration revokes too; this keeps a re-run from undoing it)
  IF to_regclass('public.document_page') IS NOT NULL THEN
    REVOKE UPDATE ON document_page FROM regbridge_app;
  END IF;
  IF to_regclass('public.import_item_check') IS NOT NULL THEN
    REVOKE UPDATE ON import_item_check FROM regbridge_app;
  END IF;
END $$;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO regbridge_app;

-- tables and sequences the owner creates later (new migrations)
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA public GRANT SELECT, INSERT, UPDATE ON TABLES TO regbridge_app;
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO regbridge_app;

\echo 'regbridge_app: grants applied to' :DBNAME
