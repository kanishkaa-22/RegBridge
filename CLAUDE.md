# RegBridge

## What it is
RegBridge maps regulatory requirements to product artifacts, with human review.
Context: insurance domain, aligned with Guidewire-style product configuration.

## Tech stack
- Core backend: Java 21, Spring Boot, Spring Data JPA, Maven (use the Maven wrapper)
- Database: PostgreSQL 16
- Schema changes: Flyway migrations only (V1__..., V2__...); never edit an applied migration
- AI service (later): Python, FastAPI, separate service called by the Java backend over HTTP

## Data model
- Requirements: verbatim text, source, section, URL, retrieval date
- Artifacts: form / rule / rate / policy, per product, with effective and expiration dates
- Mappings: link a requirement to an artifact; status pending / approved / rejected, with reviewer and comment
- Audit log: records every change

## Database
- Schema draft: docs/schema-draft.sql. This is the source for Flyway migration V1;
  once V1 exists, schema changes go through new migrations only.
- Databases: regbridge_dev = development with synthetic data (use this now);
  regbridge = real data only (later).
- Synthetic test data: docs/synthetic-data/seed-data.sql (3 fictitious P&C products,
  300 in-force policies). All rows have is_synthetic = true. Load into regbridge_dev only,
  after Flyway has created the schema. Never mix with real regulation data.
- Regenerate: python docs/synthetic-data/generate_synthetic.py --policies 300 --seed 42
- Remove synthetic rows: docs/synthetic-data/900_remove_synthetic.sql
- Never edit seed-data.sql by hand; change the generator and regenerate.

## Core rules
- AI only suggests mappings; a human reviewer approves or rejects them
- Requirement text is stored verbatim and never altered
- Every create/update/status change writes an audit log entry

## Working style
- Propose a plan before writing code; wait for approval
- Work in small steps: one feature at a time
- Explain design choices briefly (I need to justify them to mentors)
- Write tests for service-layer logic

## Security
- Never hardcode passwords or secrets; read them from environment variables (e.g. DB_PASSWORD)
- Keep local config files and .env in .gitignore

## Current stage
- Schema draft and synthetic data generator ready (in docs/)
- Next: review schema, then set up Spring Boot project with Flyway
- Later: real-time data sources for regulations and artifacts