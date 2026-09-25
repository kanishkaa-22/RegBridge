# RegBridge

## What it is
RegBridge maps regulatory requirements to product artifacts, with human review.

## Data model (PostgreSQL)
- Requirements: verbatim text, source, section, URL, retrieval date
- Artifacts: form / rule / rate / policy, per product, with effective and expiration dates
- Mappings: link a requirement to an artifact; status pending / approved / rejected, with reviewer and comment
- Audit log: records every change

## Current stage
- Designing the data model first
- Looking for real-time data sources for regulations and artifacts