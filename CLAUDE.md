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
- Regulation: parent of requirements (e.g. a state insurance regulation), with source_snapshot recording what was retrieved and when
- Requirements: verbatim text (immutable; changed wording = new row), source, section, URL, retrieval date
- Artifacts: form / rule / rate / guideline, per product, versioned, with effective and expiration dates
- In-force policies: customer policies linked to the artifacts they use (not an artifact type)
- Mappings: requirement ↔ artifact; status pending / approved / rejected; AI suggests, only a human reviewer decides
- Audit log: append-only, written by database triggers on every table

## Database
- Schema draft: docs/schema-draft.sql. For now, load it manually with psql into
  regbridge_dev to test it with the seed data. Once it works, it becomes Flyway
  migration V1; after that, schema changes go through new migrations only.
- Databases: regbridge_dev = development with synthetic data (use this now);
  regbridge = real data only (later).
- Synthetic test data: docs/synthetic-data/seed-data.sql (3 fictitious P&C products,
  300 in-force policies). All rows have is_synthetic =true. Load into regbridge_dev only,
  after the schema exists. Never mix with real regulation data.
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

## Current stage
- Schema review done; decisions recorded in Data model
- schema-draft.sql was empty; being rewritten from the review
- Next: write schema-draft.sql, load it with seed data into regbridge_dev, then set up Spring Boot with Flyway
- Later: real-time data sources for regulations and artifacts