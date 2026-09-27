# RegBridge

## What it is
Context: Indian general insurance, regulated by IRDAI; aligned with Guidewire-style product configuration.
Scope: Indian regulation only. Currency INR. Real regulator reference data (e.g. IRDAI) is loaded as data, not hardcoded in the schema.

## Tech stack
- Core backend: Java 25 (LTS), Spring Boot 4.1.1, Spring Data JPA, Maven (use the Maven wrapper)
- Java project lives in core/ (package com.regbridge.core); run it with core/mvnw
- Database: PostgreSQL 18
- Schema changes: Flyway migrations only (V1__..., V2__...); never edit an applied migration
- AI service (later): Python, FastAPI, separate service called by the Java backend over HTTP

## Data model
- Regulation: parent of requirements (e.g. an IRDAI regulation or master circular), with source_snapshot recording what was retrieved and when
- Requirements: verbatim text (immutable; changed wording = new row), source, section, URL, retrieval date
- Artifacts: form / rule / rate / guideline, per product, versioned, with effective and expiration dates
- In-force policies: customer policies linked to the artifacts they use (not an artifact type)
- Mappings: requirement ↔ artifact; status pending / approved / rejected; AI suggests, only a human reviewer decides
- Audit log: append-only, written by database triggers on every table

## Database
- Schema: core/src/main/resources/db/migration/ (V1__init_schema.sql = base schema;
  V2__mapping_decision_final.sql = approved/rejected decisions can't change), applied by Flyway
  when the app starts. Never edit an applied migration; schema changes go in new
  migrations (V2__..., V3__...).
- Database role: regbridge_owner owns regbridge_dev and runs the Flyway migrations.
  regbridge is still owned by postgres (to be revisited before real data is loaded).
  The app reads DB_URL, DB_USER (default regbridge_owner) and DB_PASSWORD from the
  environment; DB_URL defaults to regbridge_dev.
- Databases: regbridge_dev = development with synthetic data (use this now);
  regbridge = real data only (later).
- Synthetic test data: docs/synthetic-data/seed-data.sql (3 fictitious Indian general
  insurance products: commercial vehicle, employees' compensation, CGL; 300 in-force
  policies; a fictitious regulator with 10 requirements; AI-suggested mappings; 5 users:
  seeder (admin), Reviewer A, Reviewer B, inactive Reviewer C, Viewer). All rows have is_synthetic =true. Load into regbridge_dev only,
  after Flyway has created the schema. Never mix with real regulation data.
- Regenerate: python docs/synthetic-data/generate_synthetic.py --policies 300 --seed 42
- Remove synthetic rows: docs/synthetic-data/900_remove_synthetic.sql
- Never edit seed-data.sql by hand; change the generator and regenerate.

## Core rules
- AI only suggests mappings; a human reviewer approves or rejects them
- Requirement text is stored verbatim and never altered
- Every insert, update and delete writes an audit log entry (via database triggers)

## Working style
- Propose a plan before writing code; wait for approval
- Work in small steps: one feature at a time
- Explain design choices briefly (I need to justify them to mentors)
- Write tests for service-layer logic

## Security
- Never hardcode passwords or secrets; read them from environment variables (e.g. DB_PASSWORD)
- Keep local config files and .env in .gitignore
- Dev-only identity: the X-User-Id header names the acting user until Spring Security is added.
  It works only when regbridge.dev-auth.enabled=true (default false). Enable it only in
  core/config/application-local.yml (git-ignored), run with the "local" profile:
  .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local". Never enable it anywhere else.
- Write transactions set the audit actor with set_config('app.user_id', <user>, true)
  (transaction-local, never session-wide: connections are pooled)
- The app's database role must not have TRUNCATE on any table (TRUNCATE skips the audit
  triggers). regbridge_owner owns the tables, so this needs a separate runtime role
  with restricted grants, added in a later migration.

## Current stage
- Spring Boot 4.1.1 project in core/; the schema is Flyway migrations V1 + V2
- regbridge_dev rebuilt: owned by regbridge_owner, V1 + V2 applied by Flyway, seed data reloaded
- Feature 1 done: GET /api/mappings review queue (read-only, single query, tested)
- Feature 2 done: POST /api/mappings/{id}/approve and /reject (human decision, row lock,
  audit actor via set_config, errors as Problem Details RFC 9457, dev-only X-User-Id)
- regbridge (real data) is still empty
- Later: real-time data sources for IRDAI regulations and artifacts
