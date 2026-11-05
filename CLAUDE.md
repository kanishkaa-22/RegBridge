# RegBridge

## What it is
Context: Indian general insurance, regulated by IRDAI; aligned with Guidewire-style product configuration.
Scope: Indian regulation only. Currency INR. Real regulator reference data (e.g. IRDAI) is loaded as data, not hardcoded in the schema.

## Tech stack
- Core backend: Java 25 (LTS), Spring Boot 4.1.1, Spring Data JPA, Maven (use the Maven wrapper)
- Java project lives in core/ (package com.regbridge.core); run it with core/mvnw
- Database: PostgreSQL 18
- Schema changes: Flyway migrations only (V1__..., V2__...); never edit an applied migration
- AI service: Python 3.14 project in ai-service/ (see "AI service" below); it calls the backend over HTTP.
  A FastAPI endpoint comes only when the backend needs to call the service
- Reviewer UI: React + TypeScript + Vite in ui/ (see "UI" below), served by Spring Boot from the same origin

## Data model
- Regulation: parent of requirements (e.g. an IRDAI regulation or master circular), with source_snapshot recording what was retrieved and when
- Requirements: verbatim text (immutable; changed wording = new row), source, section, URL, retrieval date, and
  context (V15): the words printed around the text that it needs (chapter title, headings, cross-references, a list
  item's lead-in), labelled pieces, each as printed, never part of the verbatim text
- Artifacts: form / rule / rate / guideline, per product, versioned, with effective and expiration dates
- In-force policies: customer policies linked to the artifacts they use (not an artifact type)
- Mappings: requirement ↔ artifact; status pending / approved / rejected; AI suggests, only a human reviewer decides
- Suggestion runs (V8): one submission of the AI service (model name and version, counts per outcome);
  every AI suggestion links to its run and carries the AI's rationale and optional flags (warnings for
  the reviewer, at most 5, e.g. "number_mismatch: 15 days vs 14 days")
- Applicability decisions: "this requirement version does not apply to this product", with a reason;
  proposed and confirmed by two different reviewers; withdrawn by a later withdrawal record (own maker-checker)
- Carry forward (V6): after new wording or a new artifact version, a decision can be proposed again on the
  newest version, linked to the old one (mapping.carried_forward_from with origin carried_forward;
  applicability_decision.carried_forward_from)
- Source documents (V7): the uploaded regulation file itself (PDF, HTML or plain text, at most 20 MB),
  stored in the database with its SHA-256 (verified by a CHECK), immutable; source_snapshot.document_id
  links a regulation's snapshot to it
- Import batches (V7): one document into one regulation (a new version of an existing one, or a new one),
  with items (section + verbatim text, classified new / changed / unchanged / retire); pending until a
  second reviewer confirms; requirement.import_batch_id records which import created a requirement; origin (V14)
  manual (a reviewer is the maker) or ai_suggested (the AI service is the maker), items with an optional maker_note
- Audit log: append-only, written by database triggers on every table (file contents are left out)

## Database
- Schema: core/src/main/resources/db/migration/ (V1__init_schema.sql = base schema;
  V2__mapping_decision_final.sql = approved/rejected decisions can't change;
  V3__manual_mappings_maker_checker.sql = note column, maker-checker and manual-needs-creator
  CHECKs, note fixed after insert; V4__coverage_cells.sql = coverage_cells(as_of) function
  replacing the old v_requirement_coverage view; V5__applicability_decisions.sql =
  applicability_decision table with maker-checker, one active decision per pair, final decisions,
  and coverage_cells with the not_applicable status; V6__change_impact_carry_forward.sql = origin
  carried_forward, carried_forward_from links on mapping and applicability_decision (fixed after
  insert, checked by triggers), and the change_impacts(today, due_soon_days) function;
  V7__regulation_import.sql = source_document, import_batch, import_item, the data-kind guard, and
  audit_trigger without file contents; V8__suggestion_intake.sql = role service, suggestion_run,
  mapping.suggestion_run_id / rationale / flags (strict: ai_suggested <=> run + rationale; fixed after
  insert), and a service account never reviews or creates decisions, imports or documents;
  V9__authentication.sql = BCrypt password_hash (cost >= 10, CHECK), must_change_password, failed_login_count,
  locked_until; no password for service accounts; service_api_key (key_id + SHA-256 key_hash, expiry, revocation
  once by an admin); synthetic credentials refused where regbridge.data_kind = 'real'; the last active admin (per
  data kind) can't be demoted or deactivated; audit_trigger also drops password_hash and key_hash;
  V10__mapping_review_seconds.sql = mapping.review_seconds, nullable, 1 to 3600, only on a decided mapping and set
  only by the update that decides it; V11__document_pages.sql = source_document.text_extraction (extracted /
  not_permitted / not_supported / failed; null before V11) and page_count, document_page (one row per page: text_source
  text_layer / ocr_layer / none, the text in a column named content so the audit log leaves it out; written once with
  its document, never changed, deleted only with a synthetic document); V12__verbatim_check.sql = import_item
  verbatim_status (found / not_found / not_checked; null for retire), verbatim_page_to, verbatim_ocr, verbatim_note,
  import_item_check (the confirming reviewer's sign-off with a reason, only for not_found / not_checked items of a
  pending batch, never by its maker or a service account, final), and a batch is confirmed only when every such item
  has the confirmer's sign-off; V13__ocr_correction.sql = import_item corrected_from_ocr + corrected_by (the batch's
  maker, only on a document with OCR pages); V14__ai_import_maker.sql = import_batch.origin (ai_suggested <=> created
  by a service account; V8's import_batch_no_service_user replaced by a reviewer-only check: the service may be a
  batch's maker, never its checker), import_item origin = its batch's, import_item.maker_note (1 to 2000 characters,
  fixed); V15__requirement_context.sql = import_item.context and requirement.context (jsonb, null or 1 to 20 pieces
  {kind chapter / heading / refers_to / lead_in, label 1-100, text 1-2000}; context_pieces_valid CHECK; fixed by the
  existing whole-row triggers), applied by Flyway
  when the app starts. Never edit an applied migration; schema changes go in new
  migrations (V2__..., V3__...).
- Database roles: regbridge_owner owns the schema and runs the Flyway migrations (FLYWAY_USER, default
  regbridge_owner, and FLYWAY_PASSWORD). The app connects as the runtime role regbridge_app (DB_USER, default
  regbridge_app, and DB_PASSWORD): SELECT, INSERT, UPDATE only - no DELETE (the app never deletes), no TRUNCATE
  (would skip the audit triggers), no DDL, audit_log SELECT and INSERT only, flyway_schema_history SELECT only.
  The role and its grants come from docs/db/runtime-role.sql, run by a superuser per database (idempotent; again
  after migrating a database for the first time); its password is set with \password, never stored in a file.
  Later tables get the same rights through ALTER DEFAULT PRIVILEGES. DB_URL defaults to regbridge_dev.
- Databases: regbridge_dev = manual testing with synthetic data (running the app, curl);
  never used by automated tests. regbridge = real data only (later).
- Each database says what it holds: ALTER DATABASE regbridge SET regbridge.data_kind = 'real' (and
  'synthetic' for regbridge_dev), set once by the owner, outside migrations. Not set = synthetic only.
  Uploaded documents take their kind from this setting, and the V7 trigger refuses the other kind, so a
  misconfigured app can't put real documents into regbridge_dev or synthetic ones into regbridge.
- Synthetic test data: docs/synthetic-data/seed-data.sql (3 fictitious Indian general
  insurance products: commercial vehicle, employees' compensation, CGL; 300 in-force
  policies; a fictitious regulator with 10 requirements; AI-suggested mappings, all from one suggestion
  run (synthetic-mapper 0.1) of the AI service account, with rationales and two with flags; 6 users:
  seeder (admin), Reviewer A, Reviewer B, inactive Reviewer C, Viewer, Synthetic AI service (service); 3 confirmed not-applicable
  decisions; 8 earlier approved mappings made stale by the 11(3) rewording and the v2 artifacts, incl.
  CVP-R06 v1 expiring on 2027-01-01 when CVP-R06 v2 starts). All rows have is_synthetic =true. Load into regbridge_dev only,
  after Flyway has created the schema. Never mix with real regulation data.
- Demo credentials (synthetic data only, documented on purpose): every synthetic person logs in with the password
  RegBridge-Demo-2026; the synthetic AI service's API key is rbk_demoaisvc001_SYNTHETIC-demo-key-not-secret-0123456789abc.
  They can never work on real data: V9 refuses synthetic credentials where regbridge.data_kind = 'real', and the app
  refuses synthetic logins there.
- Real environment tools (docs/real-data/; setup in docs/real-data/setup.md): Migrate (com.regbridge.core.db.Migrate,
  .\mvnw.cmd -q compile exec:java "-Dexec.mainClass=com.regbridge.core.db.Migrate" from core/; the app's own
  migrations as regbridge_owner, password from FLYWAY_PASSWORD or a hidden prompt, shows what is pending and asks for
  the database's name; default regbridge, refuses regbridge_dev; sets UTC itself, as exec:java runs in Maven's JVM);
  SchemaGuard refuses to start unless Flyway's read-only validation passes (nothing pending or changed; as the app's
  role), so the real instance (REGBRIDGE_FLYWAY_ENABLED=false, no owner password) can't run on an unmigrated
  database; it runs before JPA starts (SchemaGuard.BeforeJpa: the EntityManagerFactory depends on it, so Hibernate's
  ddl-auto validate can't fail first with "missing column"), and SchemaBehindFailureAnalyzer (META-INF/spring.factories)
  prints one sentence and what to do; run-instance.ps1 -Environment synthetic|real (npm run build:backend, then clean package in a build copy
  under %LOCALAPPDATA%\RegBridge, one jar per environment; ports 8080 / 8081, hostnames, cookie names, expected data
  kind, the other's URL, UTC; FLYWAY_PASSWORD removed for real); backup-real.ps1 (pg_dump --format=custom --create as
  the owner, only while regbridge says data_kind real, into %USERPROFILE%\RegBridge-backups or -OutDir, refused
  inside the repo; .sha256 and per-table .counts beside it); restore-check.ps1 -Dump (throwaway postgres:18 in
  Docker; reads the dump's ALTER DATABASE ... SET lines and source locale without connecting, creates the database
  itself with a locale the container has (a Windows dump names e.g. English_India.1252, unknown on Linux; the output
  notes the replacement), restores without --create, applies those settings; compares checksum, counts, data kind
  against the dump's own value, schema version; removes the container; PASS / FAIL). Shared helpers: common.ps1. All four are ASCII (Windows PowerShell 5.1 reads BOM-less files as ANSI).
- First real admin (regbridge, once): from core/ run .\mvnw.cmd -q compile exec:java
  "-Dexec.mainClass=com.regbridge.core.security.HashPassword" (asks twice, checks the password rules, prints only the
  BCrypt hash); then psql -U regbridge_owner -d regbridge and at the psql prompt (not on the PowerShell command line:
  the hash contains $): INSERT INTO app_user (email, display_name, role, password_hash, must_change_password) VALUES
  ('<email>', '<name>', 'admin', '<hash>', true); The first login then asks for a new password. Every other user is
  created by an admin (POST /api/admin/users).
- Regenerate: python docs/synthetic-data/generate_synthetic.py --policies 300 --seed 42
- Remove synthetic rows: docs/synthetic-data/900_remove_synthetic.sql
- Never edit seed-data.sql by hand; change the generator and regenerate.
- The AI service's seed fixture (ai-service/tests/fixtures/seed_snapshot.json) is generated from the generator by
  ai-service/scripts/export_seed_fixture.py; regenerate it after changing the generator, never edit it by hand.

## Testing rules
- Verification runs (before reporting results or committing) always use .\mvnw.cmd clean test from core/:
  VS Code's Java extension compiles into target/ too, and its compiler writes class files even for code
  with errors, so a run without clean can report "nothing to compile" and hide compile errors.
- Run tests from core/: .\mvnw.cmd test. Docker Desktop must be running; database tests use
  a throwaway PostgreSQL 18 container (Testcontainers, image postgres:18). No DB_PASSWORD needed.
- Database tests use @WithPostgres (one shared container per test run; Flyway applies all
  migrations as the owner; docs/db/runtime-role.sql grants regbridge_app; seed-data.sql is loaded once via psql in
  the container).
- Database tests run as the runtime role: every pooled connection does SET ROLE regbridge_app, so a test has exactly
  the app's rights. Safety-net tests (direct SQL proving a trigger or constraint refuses something) and tests that
  need a right the app lacks (DELETE) use OwnerSql explicitly: owner.update(...) runs as the owner inside the test's
  own transaction (savepoint + SET LOCAL ROLE, rolled back with the test). Using it: ApplicabilityDatabaseTest,
  ImportDatabaseTest, ManualMappingDatabaseTest, MappingDecisionDatabaseTest, SuggestionDatabaseTest (safety nets),
  MappingHistoryDatabaseTest (deletes), AuthenticationSchemaTest (V9 safety nets), ReviewSecondsDatabaseTest (V10),
  DocumentPagesDatabaseTest (V11), ImportVerbatimDatabaseTest (V12, V13), AiImportDatabaseTest (V14),
  RequirementContextDatabaseTest (V15). Test PDFs are generated by the tests
  (DocumentTextTest: born-digital, invisible OCR layer, blank page, encrypted without extraction or printing, password);
  never a real document. RuntimeRoleTest logs in directly
  as regbridge_app and proves what it may not do.
- SecurityMatrixTest: every endpoint x every caller (allowed = the request reaches the controller; otherwise 401 /
  403 from the security layer). A new endpoint needs a rule in AccessRules and an entry in the test's EXPECTED table.
- Web tests (@WebMvcTest) use the real security chain: @WithWebSecurity, a default caller @WithAuthenticatedUser
  (role reviewer unless set), per request .with(TestAuth.as(id, role)) and .with(csrf()) on writes. Cookie
  attributes and CSRF rotation are only checked over real HTTP (AuthenticationFlowTest): MockMvc's csrf() swaps
  the CSRF repository. Tests over HTTP (RANDOM_PORT) log in for real with HttpLogins (seed users, demo password;
  the AI service with the demo API key). Tests run with BCrypt cost 10 and no practical login limit
  (src/test/resources/config/application.yml); the limit has its own tests.
- Seed rows may only be changed in transactions that roll back.
- Tests that commit may only commit rows they created themselves.
- Count assertions use live counts, never fixed numbers.
- No @DirtiesContext (it would stop the shared container under other test contexts).
- regbridge_dev is for manual testing only; tests can't reach it (src/test/resources/config/application.yml).
- The test JVM runs in UTC (maven-surefire-plugin argLine): the container rejects the
  Windows JVM's default zone name Asia/Calcutta.

## API conventions
- Read endpoints return DTOs (never entities); each list or detail runs a fixed number of SQL
  statements (no N+1), proven by statement-count tests.
- Every list is paged: ?page=0&size=20&sort=key,asc. Page index is 0-based; default size 20,
  maximum 100 (larger sizes are silently capped). Response shape (PageResponse):
  {items, page, size, totalItems, totalPages, hasNext, sort}.
- Sort keys are whitelisted per endpoint (unknown key = 400 listing the allowed ones); the id is
  always appended last so the order is stable.
- Every DTO shows synthetic (true for seed data).
- Errors are Problem Details (RFC 9457) with type urn:regbridge:problem:<name>; unknown ids in
  detail endpoints return <resource>-not-found (404). Status codes: 400 bad input, 403 not allowed
  (incl. maker-checker), 404 unknown id, 409 conflict with existing state (already decided,
  already exists), 413 an uploaded file is too large, 415 an uploaded file's format is not accepted,
  422 a business rule about what is referenced (superseded requirement, expired artifact,
  synthetic/real mix, an import match that can't work).
- Timestamps: API fields such as "at", "reviewedAt", "retrievalDate" are UTC (…Z). Exception:
  values inside an audit history's "changes" are shown exactly as stored in the audit log
  (raw JSON, may carry the database offset +05:30); the event's "at" is UTC.

## Core rules
- AI only suggests mappings; a human reviewer approves or rejects them
- Approved means the artifact addresses the requirement AND complies with it. An artifact that addresses it
  but conflicts (e.g. 15 days where the requirement says 14) is rejected, so coverage shows the gap. The AI
  still suggests such pairs, with a conflict flag; its training treats them as negatives.
- The AI service is a service account (role service): it can only submit suggestions (POST
  /api/suggestion-runs) and never reviews or creates anything else (service 403 + V8 triggers). Every
  suggestion is pending, origin ai_suggested, linked to its run, with a rationale (required) and optional
  flags. Malformed input fails the whole request (400); data conditions skip the item with a reason, first
  that applies: duplicate_in_batch, requirement_not_found, artifact_not_found, synthetic_real_mix,
  requirement_superseded, artifact_expired, not_applicable (confirmed decision), pair_exists (any status).
  At most 200 suggestions per run; confidence rounded half-up to 3 decimals. An optional idempotencyKey
  per service account makes a retry return the original run (200, run and counts only: per-item results
  are not stored); without a key, a re-run skips every existing pair.
- Maker-checker: nobody approves or rejects a mapping they created (service 403 + V3 CHECK)
- Applicability: a reviewer proposes "not applicable" (reason required); a different reviewer
  confirms or rejects (service 403 + V5 CHECK). One active decision per requirement x product
  (pending, or confirmed and not withdrawn); after a rejection the pair may be proposed again.
  Decisions are final; to undo a confirmed one, propose a withdrawal (a new record, its own
  maker-checker). A decision belongs to one requirement version: new wording is assumed to apply
  until reassessed.
- The coverage report reflects current knowledge: applicability decisions count whatever asOf is;
  asOf only selects which artifacts and regulations are in force. A confirmed not_applicable wins
  over the mapping status; hasApprovedMappings flags the contradiction (not applicable but approved
  mappings exist), and statusIfApplicable shows what the cell would otherwise be.
- Change impact: approved mappings and confirmed not-applicable decisions on superseded wording, and
  approved mappings to an artifact version older than the newest non-expired one (future versions
  included), need reassessment. An item is resolved once the new version is decided (approved, rejected
  or not applicable); a pending proposal keeps it open. Computed on demand by change_impacts (no stored
  state). Urgency: overdue (old wording replaced or old version expired), due_soon (old version expires
  within regbridge.impact.due-soon-days, default 90), upcoming, no_end_date. The summary's
  changes.supersededRequirementsWithItems and changes.artifactFamiliesWithItems count only changes that
  produced at least one item (open or resolved, after the filters); an artifact family is product + type +
  artifact code, and a family with a newer version but no approved mapping to an older one is not counted.
- Carry forward never approves anything: the new record is pending and goes through maker-checker.
  A mapping goes to the newest wording and the newest non-expired artifact version in one step; a target
  pair that already has a mapping (e.g. a pending AI suggestion) is a 409 naming it. A not-applicable
  carry forward needs a new reason (the old one was written for the old wording).
- Regulation import: a document is uploaded first (same bytes again = 409 naming the stored one); a
  reviewer creates an import batch with the document's sections and verbatim text (origin manual), or the AI
  service proposes one from the document's text (b4: origin ai_suggested, the service account as maker, the
  splitter's notes as maker notes). Nothing outside the batch changes until a different reviewer confirms
  (maker-checker; the maker may cancel, a checker rejects with a reason). The AI service never confirms, rejects or
  cancels (403 + V14), so any reviewer may confirm its batch, and an AI batch can't be cancelled (a reviewer rejects
  it). A real database starts without a regulator: an admin creates one (POST /api/admin/regulators: code, name,
  website; jurisdiction IN; real or synthetic as the database; 409 regulator-already-exists).
  Confirmation writes the regulation (if new), a source_snapshot and the requirements: new sections
  become current, changed wording supersedes the old row (which creates change-impact items), retired
  sections stop being current. Items match current requirements by section (whitespace and case
  ignored; matchRequirementId for renumbering); whitespace-only differences count as unchanged;
  sections not in the batch stay current unless listed in retireSections. One pending batch per
  regulation; a stale batch (the regulation changed meanwhile) can't be confirmed (409); a document is
  imported by at most one confirmed batch. An import never changes an existing regulation's metadata.
- Document text (b1): at upload the document's text is extracted page by page (DocumentText, PDFBox 3, local, content
  order, \n line breaks) and stored with it (document_page); each page says text_layer, ocr_layer (most characters
  drawn invisibly: an OCR layer over a scan) or none. A PDF whose own permissions forbid extracting text is honoured
  (not_permitted: page count only). Page images: GET /api/documents/{id}/pages/{page}/image (PNG, 110 dpi, PageImages;
  allowed where printing is, even without extraction; 404 document-page-not-found, 422 page-image-not-available).
- Verbatim check (b2): verbatim means the text as printed on the official page. When a batch is created, every item
  that brings text is looked for in its document's pages (VerbatimCheck): line breaks and spaces, a word split by a
  hyphen at a line end (tried joined and kept), ligatures and lines repeated at the top or bottom of the pages (headers,
  footers, page numbers; digits ignored) don't count; every other character does, so a missing space between two
  words is a difference (VerbatimCheckTest: "fairlyat", "shallalso"); a line-end hyphen after a hyphen ("e--" /
  "proposal", a word processor's break inside "e-proposal") is tried joined too. found: in a PDF the item's page
  becomes the page it was found on (so the requirement's source link #page=n points there); never a guess otherwise.
  not_found: the note says where the closest passage is and the differing words ("15 days" / "14 days"), and that an
  OCR page may itself be wrong. not_checked: no text to compare with. Confirming needs a sign-off (item id + reason)
  from the confirming reviewer for every not_found / not_checked item (422 verbatim-sign-off-missing naming them; a
  sign-off for any other item is 400). An item whose text the maker corrected from OCR (correctedFromOcr, only on a
  document with OCR pages, else 400) records that and who corrected it.
- Page text API (b3): GET /api/documents/{id}/pages (paged; from / to; sort pageNumber; people and the AI service;
  404 unknown document, 400 to before from; 2 or 3 statements): pageNumber, textSource, text.
- Section splitting (b3, ai-service/src/regbridge_ai/sections.py, regbridge-ai propose-sections <documentId>
  [--from-page] [--to-page] [--json] [--sample N [--seed S]] [--pdf FILE [--pdftotext EXE]]
  [--submit (--regulation-id ID | --regulator-code
  --citation --title --url [--doc-type] [--published-date] [--effective-date])]; without --submit a dry run; with it an
  ai_suggested import batch (sections.import_body: one item per proposal, its notes as makerNote, its context pieces,
  nothing retired);
  it also prints the text coverage, checked independently of the splitter (sections.coverage: each line must continue
  the proposals' text where the previous one ended; share of characters inside a proposal, headings kept as context,
  every leftover passage per page) and N random proposals in full to check by hand): repeated edge lines and
  mostly-Devanagari lines dropped; chapter headings and side headings (a short line without closing punctuation just
  before a numbered paragraph) are context; a numbered paragraph ("Para 12.3") and each roman sub-item ("Para 8(ii)")
  is a section, lettered points / bullets / notes stay inside; numbers only in sequence; a heading over its
  sub-items is context; stops at a schedule / annexure heading and at a repeal chapter; text joined with spaces, a
  line-end hyphen kept and noted; headings, cross-references and lead-ins as context (above). Coverage now counts
  characters: in a section, in a context piece, numbering and punctuation between them, or leftover passages per page.
  On the master circular's Section 2 (pages 138-151: Chapters I-VIII, paragraphs 1-30): 94 proposals with 250 context
  pieces, all found by VerbatimCheck (texts on their proposed page); 76.7% of the characters in sections, 1,420 in
  context, 492 numbering and punctuation; leftovers only the "Section 2" title and Chapter IX (repeal list).
  Section 1 (Parts A-C, pages 99-137) is left out by decision (user, 2026-10-27): it is the policyholder-facing summary
  of Section 2's duties, so importing it would duplicate requirements (it is also table-shaped, "2." twice on p. 113).
- Cross-check (2026-11-01, crosscheck.py; propose-sections --pdf): every word of every proposal (text and context) is
  compared with pdftotext's text of the same pages (poppler, run locally; Git for Windows has it), an extraction
  independent of PDFBox; a word not there is a warning naming what pdftotext has ("fairly at", "nonparticipating"),
  printed with the PDF's SHA-256 and added to the section's maker note. Found by a user's dry run listing joined words
  ("fairlyat", "shallalso", ...) that this machine's extraction of the same file (PDFBox directly, the real instance's
  jar, the API path) does not produce; DocumentTextTest now also proves words drawn apart without space characters keep
  their spaces. On the circular: the only warning is "non-participating" (pdftotext drops its line-end hyphen). The
  splitter drops a line-end hyphen after a hyphen ("e--" -> "e-proposal", noted). --json output is ASCII (escaped), so a
  Windows redirect can't change its bytes.
- VerbatimCheck takes a text that occurs more than once where it starts on the item's own page (else the first
  occurrence) and notes the other pages ("The same text is also on page 107.").
- Requirement context (b5, decided 2026-10-28): headings are context, never section text; a cross-reference in a
  heading is its own "refers to" piece; a list item's lead-in (its paragraph's last sentence) is context of the items,
  and the paragraph is a section only if it states a duty besides its heading and lead-in. An import item may carry
  context (CreateImportRequest.Item.context; 400 for a piece without kind, label or text, or more than 20); each piece
  is checked against the document like the text (a piece not found makes the item not_found with a note naming it, so
  the confirming reviewer signs it off); confirmation copies it to the requirement. Exposed on the requirement list and
  detail, the mapping's requirement side (queue, detail) and the training examples. An unchanged item keeps its old
  requirement and that row's context. Keyword search still covers the verbatim text only.
- The English version of a bilingual IRDAI document is the verbatim source for requirement text.
- Requirement text is stored verbatim and never altered
- Every insert, update and delete writes an audit log entry (via database triggers)

## AI service (ai-service/)
- Separate Python project: Python 3.14 in ai-service/.venv, created with py -3.14 (plain "python" on this machine is
  Anaconda 3.13). Install: python -m pip install -e ".[dev]"; regbridge-ai download-model (once, into .cache).
- Free and local on CPU: fastembed (ONNX) with BAAI/bge-small-en-v1.5, own BM25, scikit-learn (step 3). No paid API;
  no regulation or artifact text leaves the machine. An LLM step, if ever added, is local and off by default.
- Backend over HTTP only (never the database): reads the browse APIs (artifacts with includeBody=true, mappings,
  applicability) and the training examples; writes only POST /api/suggestion-runs as the service account,
  authenticated by its API key on every request (REGBRIDGE_AI_API_KEY, sent as X-API-Key).
- Retrieve (BM25 + embeddings) -> rank (linear model over explainable features, probability of approval) -> learn.
  Version 0 = hand-set cold-start weights (tuned after seeing the seed: the seed is no accuracy evidence; that comes
  from the held-out simulation). Model name regbridge-ranker, versions 0+cold.bge-small.f1, 1+lr.bge-small.f1, ...
- Learning: regbridge-ai train reads GET /api/training-examples (approved = 1, rejected = 0; rejections in a confirmed,
  not withdrawn not-applicable cell are scope, left out; pending never). Recipe "anchored" (default): cold-start logit
  + learned corrections on standardised features, L2 penalty lambda = 10 (L-BFGS); recipe "lr" = the first design.
  Platt calibration on out-of-fold logits folded into the coefficients (isotonic from 500 labels); GroupKFold by
  requirement family (familyId). The champion is scored on the same folds (retrained per fold only on decisions up
  to its cutoff). Promotion is judged ONLY on decided audit items (A: each run flags a random 20% of its new
  suggestions "audit: random sample for evaluation"; their decisions don't depend on model scores or review order);
  training uses every decision; threshold = lowest with out-of-fold audit precision >= 0.8. Promotion only if:
  >= 30 audit decisions with >= 8 of each, average precision +0.01, wins >= 80% of 200 bootstrap resamples over
  families, Brier not worse by > 0.01, precision at threshold not lower by > 0.02. Why: the simulation showed that
  judging promotion on all decisions under the uncertainty review order promoted a much worse model (selection bias).
  Reviewers decide audit items first: GET /api/mappings?status=pending&flag=audit, then the rest of the queue in
  any order (e.g. sort=uncertainty,desc). Promotion relies on this: if audit items wait while others are decided, the
  evaluation sample shrinks, and a reviewer choosing which audit items to decide would bias it again. Models in REGBRIDGE_AI_MODEL_DIR (models/,
  git-ignored; JSON, no pickle): one champion, earlier ones retired, losers rejected. A model is never used on the
  other data kind (synthetic vs real).
- Exploration: per run 10% of the regular suggestions (rounded up, at least 1 when any candidate qualifies, at most
  10), probability 0.15 to the threshold, weighted by p(1 - p), seeded; flagged "exploration: ..." and measured
  separately by regbridge-ai evaluate.
- Suggests per requirement x product the top 3 above the threshold that don't exist yet, newest non-expired artifact
  version; skips what the backend would skip. Pairs with conflicting figures are suggested by a separate rule
  (they would pass if the figures agreed), with the reason in the rationale and the conflict flag. "Would pass" is
  judged by the COLD-START model (probability with the conflict count set to 0 >= 0.5), never by a learned champion:
  stricter learned thresholds otherwise hide conflicts (simulation run 3: 1 of 3 held-out conflicts shown; run 4 with
  this rule: 3 of 3). The confidence shown stays the champion's.
- A requirement's context (V15) is read by the matcher: BM25 terms, the glossary and the scope check use context +
  text, and each requirement sentence is embedded with its context before it; figures (number conflicts) come from the
  verbatim text only, and the rationale quotes only the verbatim sentence. Scope also knows "for Life insurance
  products", "carrying on life insurance business" and the line life. No context in the synthetic data: its results
  are unchanged.
- Flags are rule-based warnings (number/unit/amount/percentage mismatch, possible_exclusion, possible_scope); a
  stricter figure (48 hours where 72 are allowed) is a rationale note, not a flag. Rationale <= 1000 characters,
  built from the largest feature contributions.
- CLI: regbridge-ai suggest [--dry-run] [--include-existing] [--product CODE] [--json], explain <req> <artifact>,
  train [--dry-run], evaluate [--gold [--world] [--band 0.8] [--rounds] [--budget]], models, simulate, download-model.
  Runs are chunked at 200 suggestions; idempotencyKey = hash of the run body.
- Gold evaluation (evaluate --gold, learn/gold.py; SYNTHETIC only, no backend, models in a temporary folder): the
  production simulation on a demo world, then every model version (cold start, champion, retired, rejected challengers)
  scored on the held-out families against the known answers: P@1, P@3, R@5 per requirement x product cell with a right
  artifact; approval rate of the suggestions it would show at or above / below the confidence split; the share right
  above / below its own threshold (below = missed); and each promotion decision. Default world
  docs/synthetic-data/learning-demo-gold.json = the simulation's world + D5 (a Customer Information Sheet per product
  restating 40% of its duties: a second right artifact) + D6 (near-copies: a laxer figure = conflict, or limited to
  another line = distractor), from learning_demo.build(multi=True) with its own random generator (the other worlds stay
  byte-identical; both files written by generate_synthetic.py --learning-demo). The report's section 5 holds it.
- Settings: REGBRIDGE_AI_* environment variables or ai-service/.env (git-ignored; .env.example committed);
  REGBRIDGE_AI_TODAY reproduces a run as of a date. One configuration per environment: REGBRIDGE_AI_ENV_FILE names
  the env file (e.g. .env.real from .env.real.example; a named file that is missing stops the CLI, exit 2), and
  REGBRIDGE_AI_DATA_KIND (default synthetic) is checked against GET /api/environment before anything is read
  (mismatch: refused, exit 3); the model directory defaults to models/<data kind>.
- Tests: pytest from ai-service/ (no network: socket guard, backend mocked with respx, deterministic hashing
  embedder, seed fixture); pytest -m model runs the real-model tests offline from the cache. The coding rules below
  apply (every regex has matching and non-matching tests; tests/test_hygiene.py is the SourceHygieneTest counterpart).

## UI (ui/)
- React 19 + TypeScript 5.9 + Vite 8, Mantine 9 (components), TanStack Query 5, React Router 8, openapi-fetch +
  openapi-react-query; tests Vitest + Testing Library + MSW (fake backend). Exact versions in ui/package.json, each
  at least two weeks old when chosen; Node 24 (TypeScript 7 is not used yet: openapi-typescript and typescript-eslint
  need 5.x; jsdom 29, as 30 needs Node 24.15).
- No hand-written API types: ui/openapi.json is a committed copy of GET /v3/api-docs, src/api/schema.d.ts is generated
  from it (npm run gen; never edit it). OpenApiSnapshotTest (backend) fails when the copy is stale; after an API change:
  .\mvnw.cmd test -Dtest=OpenApiSnapshotTest "-Dregbridge.openapi.write=true" from core/, then npm run gen in ui/,
  commit both. The spec is shaped for clients (OpenApiConfig): stable operation ids (controller + method), page / size
  / sort as query parameters, every property required (Jackson always writes it), null only where a value can be null
  (everything but primitives, lists and id; enums too, with null among their values: a coverage cell's reason is null
  when covered), Problem Details on 4XX; the logged-in user is never a parameter.
  Schema names are the record's simple name, so two records with the same name (Person, Event, Item, ...) would share
  one schema: nested records that would collide get @Schema(name = "<Outer><Inner>"), e.g. MappingHistoryEvent.
  A @JsonRawValue String is declared as what it really is: @ArraySchema(schema = @Schema(implementation = X.class))
  (the histories' changes: AuditChange {field, old, new}) or @Schema(type = "object") (artifact attributes); a field
  with @JsonInclude(NON_NULL) is not required. OpenApiSchemaNamesTest fails on a name used by two records, a schema
  whose fields differ from its record, an undeclared raw field, or an omittable field marked required.
- Component tests answer with real data: src/test/fixtures/*.json are responses captured from regbridge_dev (synthetic
  only) by node scripts/capture-fixtures.mjs [baseUrl] (backend running; logs in as the demo viewer, then the demo
  admin for the administration page, only reads), and the MSW handlers serve them. Import answers can't be captured
  from regbridge_dev without changing it: REGBRIDGE_CAPTURE_FIXTURES=1 npm run e2e saves them (e2e/demo-story.e2e.ts: imports, import-pending,
  import-confirmed, import-history) from the E2E's throwaway database, same seed. The capture script also refreshes
  the older fixtures, which drift daily (dates, days until a change): keep only what a step needs (variants such as an audit item are copies of a real item with one field changed).
  fixtures.test.ts checks every fixture against its schema in openapi.json (types, null, required, undeclared fields,
  enums): after an API change it fails until the fixtures are captured again, and it catches a spec that describes
  something other than what the server sends.
- src/api/client.ts is the only way to the backend: same origin; adds X-XSRF-TOKEN (from the XSRF-TOKEN cookie) to
  every write, retries a write once after csrf-invalid with a fresh token, and turns a 401 (other than /api/auth/me and
  /login) into "session ended" (back to the login page with the server's reason). Errors are shown with ProblemAlert
  (title + detail of the Problem Detail; never a stack trace or raw response).
- Auth flow: GET /api/auth/csrf and /api/auth/me on load; RequireAuth sends nobody-logged-in to /login and a
  temporary password to /change-password; after a password change the server ended the session, so the UI asks for a
  new login. src/auth/permissions.ts mirrors AccessRules only to show or hide buttons (the server decides).
- One session for all tabs: REGBRIDGE_SESSION is the browser's HttpOnly session cookie (no Max-Age / Expires, so
  closing the browser ends it; never per-tab tokens). Tabs stay in step through a BroadcastChannel
  (src/auth/sessionSync.ts, "regbridge-session"): a tab announces its login, logout, own password change and a session
  it found ended (any 401); the others follow at once (login page with the reason, or reload who is logged in after
  a login), without answering back. A tab also asks GET /api/auth/me again whenever it comes back into view, so a
  timeout or an admin's change is noticed there too (and announced).
- Times in the UI are IST ("17 Oct 2026, 11:45 IST"); the API stays UTC.
- Environments (real-data phase a): the same app runs twice, synthetic (regbridge_dev) and real (regbridge), each with
  its own users, never one app switching databases. GET /api/environment (anyone; package environment) returns
  dataKind from the database (DataKind), otherEnvironmentUrl (regbridge.environment.other-url /
  REGBRIDGE_OTHER_ENVIRONMENT_URL, null when empty) and singleOperator (fewer than two active reviewers or admins;
  logged-in people only, null otherwise). EnvironmentGuard refuses to start when the database's kind differs from
  regbridge.environment.expected-data-kind (REGBRIDGE_EXPECTED_DATA_KIND, default synthetic). The UI shows the badge
  on every page and the login page (src/app/Environment.tsx: SYNTHETIC orange, REAL filled dark indigo, a colour
  used for nothing else), "Switch to the ... environment" (log in there separately) and the single-operator banner
  (maker-checker stays on; texts in pageGuides.ts ENVIRONMENT_TEXT, explained in the dashboard's guide).
  Separate hostnames in the browser (http://synthetic.localhost:8080, http://real.localhost:8081; Edge and Chrome
  resolve *.localhost to the machine and treat it as secure, so the Secure cookies work) keep cookies, localStorage
  and the tab-sync channel apart; the session cookie's name is also a setting (REGBRIDGE_SESSION_COOKIE, default
  REGBRIDGE_SESSION; the real instance uses REGBRIDGE_SESSION_REAL; SessionCookieNameTest), and the E2E proves two
  hostnames keep two sessions. Scripts and the AI service use http://localhost:<port> (API key, no cookies; Windows
  itself may not resolve *.localhost). Time zone: the app runs in UTC (decided 2026-10-25): spring-boot:run gets
  -Duser.timezone=UTC from the pom, the real instance refuses to start in any other zone (EnvironmentGuard), and the
  business date is India's explicitly (BusinessDate, BusinessDateTest: a new day at 18:30 UTC).
- Every page header has a small "How to read this page" button (GuideButton) that opens a side drawer with the full
  guide (closed by default, never opens by itself): what the page answers, one entry per column, line in a cell, badge,
  colour, filter, sort option and button, a worked example built from the page's first row (fixed fallback), what to
  do, related pages. Every entry also has a short definition (1-2 sentences): column headers show an (i) icon
  (HelpHeader), badges, legend items, metric labels, model versions and citations a dotted underline (Term); the
  definition opens on hover (300 ms pause to open and close), keyboard focus and tap, with "More..." (or Enter) to the
  drawer at that entry. A first visit shows one dismissible hint line (remembered in localStorage, which may be
  unavailable). All guide text lives in ui/src/help/pageGuides.ts, incl. the four rules stated once (RULES: covered,
  not applicable, carry forward, approved). Shares show their counts ("90% (9 of 10)", shareText); runs on synthetic
  data are labelled. A button that is not allowed here (e.g. deactivate on your own row, approve on your own
  mapping) is a ReasonButton: aria-disabled, still focusable, clicks ignored, its reason shown on hover, keyboard
  focus and tap and given to screen readers as its description (a disabled button would reach mouse users only).
  Professional tone: keep codes, citations and model versions, define them. A new page needs a
  guide id in PAGE_ROUTES (App.tsx) and an entry for every header and badge, or guides.test.tsx fails.
- Review queue (/queue): views audit sample (GET /api/mappings?status=pending&flag=audit), all pending (sortable:
  oldest, most uncertain, highest confidence), approved, rejected, each tab with its count; without a view in the
  address it opens on the audit sample if that has items, else on all pending; view, sort and page live in the address.
  Approve (comment optional) and reject (reason required) in a dialog; 409 already decided and maker-checker shown
  from the Problem Detail. Approve/reject are disabled on one's own mapping (createdById) with the reason.
- Review time: the mapping detail page counts the visible time since it opened (useVisibleSeconds, Page Visibility
  API: paused while the tab is hidden) and sends it with approve / reject as reviewSeconds; decisions from the queue
  list send null (not timed). The server keeps 1 to 3600 s, anything else is unknown, never affecting the decision;
  old clients without the field decide as before. Median with its count (from 10 timed decisions, else "Not enough
  timed decisions yet (n = ...)") on the dashboard's AI card and per model version on /ai-runs (GET /api/ai-metrics
  reviewTime). Browser-reported: indicative, not tamper-proof.
- Mapping detail (/mappings/{id}): requirement (verbatim) and artifact text side by side, conflicting figures from
  the AI's flags marked in both (artifact's value first in the flag; exact text, else the number, else the number in
  words, whole words only; "not found" said plainly), the AI's rationale and flags, the decision, and the history
  timeline from the audit log (changed fields shown for changes, not for the creation).
- Dashboard (/): review waiting (and the audit sample), coverage summary, change impacts by urgency, and the AI's
  suggestions per model version (pending / approved / rejected / approved of decided, from the runs' decided counts;
  a first look only, the AI's evaluation uses the audit sample).
- Coverage (/coverage): requirement x product matrix from every cell (paged 100 at a time), as-of date, colour per
  status, not applicable hatched (a warning icon when approved mappings exist anyway), sections in natural order
  in the UI; a cell opens its details (reason, decision, counts, covering artifacts, last rejection).
- Change impacts (/impacts): open / resolved / all and urgency filters in the address; each item with its urgency,
  the decision on the old version, the newest version and progress on it, the word diff for changed wording, and
  carry forward (reviewers, while nothing exists on the new version; a note for a mapping, a new reason for a
  not-applicable decision; the new record stays pending).
- AI learning evidence (/ai-evidence): the committed simulation report (runs 1-4 pre-registered, section 5 the gold
  evaluation; ai-service/simulation-output/simulation.md,
  imported into the build; Vite may read only that folder outside ui/), marked synthetic, drawn by src/ai/report.ts:
  a small renderer for exactly the report's Markdown (headings, paragraphs, tables, details, bold, code, italic) that
  produces React elements, never HTML.
- Requirements (/requirements): browse (current wording by default, "include superseded"), regulation filter, keyword
  search (ranked); all in the address. Requirement detail (/requirements/{id}): verbatim text with source and
  retrieval, the version history (oldest first; each later wording as a word diff from the one before, from
  RequirementDetail.Version.changesFromPrevious, computed by the backend's WordDiff), the applicability panel, and the
  mappings to this wording. ?decision= marks a decision record.
- Applicability panel (ApplicabilityPanel; on the requirement detail for every product and in the coverage cell
  dialog for its pair): per product applies (assumed) / proposal pending / not applicable (confirmed) and a pending
  withdrawal; propose (reason required; current wording only), confirm or reject a pending record (never one's own:
  ReasonButton; a rejection needs a reason), withdraw a confirmed decision (a new record, its own maker-checker), and
  every decision record with its history. The review queue has a "Pending applicability proposals" tab (pending only,
  oldest first, no filters; links to the requirement with ?decision=). Shared dialogs: src/components/dialogs.tsx.
- Regulation import (/imports, /imports/new, /imports/{id}): the list (status filter in the address); a new import
  in two steps (upload the document with source URL and retrieval date, multipart through the typed client; the same
  bytes again offer "Use the stored document"; then the existing regulation it amends, one row per section with its
  verbatim text, retire sections one per line); the batch's preview (each section new / changed with its word diff /
  unchanged / retire, the impact of a change, the sections not in the batch, the document as a download) and the
  decision: a different reviewer confirms or rejects (reason required), the creator may cancel (ReasonButton says
  why otherwise). Import refusals (stale, pending exists, already imported, ...) are explained by ProblemAlert. Cut
  (Open items): a new regulation, the renumbering field, the coverage preview, the history dialog. b4: an AI-proposed
  import has an "AI-proposed" badge (list and detail), each item's maker note ("Note from ..."), and cancel is a
  ReasonButton saying to reject instead; the upload step shows the document id (for regbridge-ai propose-sections).
  b5: a requirement's context is shown above its text, greyed out and labelled "Context (not part of the requirement's
  text)", one line per piece (ContextBlock: requirement detail, mapping detail, import detail; one compact line in the
  queue and the requirements list).
- Demo reset: docs/demo/reset-demo.ps1 rebuilds regbridge_dev (hard-coded; refuses regbridge and any database with
  data_kind 'real'; refuses while anything is connected, never ends other sessions; refuses a busy port): drop and
  create (owner regbridge_owner, data_kind synthetic), roles only if missing, runtime-role.sql before and after the
  migration (its own backend on 8090 runs Flyway), the seed as the owner, one AI run with a fresh temporary model
  directory (cold start: the same demo each time; ai-service/models untouched), stops only its own backend, prints the
  demo logins. Passwords from PGPASSWORD_SUPERUSER / FLYWAY_PASSWORD / DB_PASSWORD or hidden prompts (never in a file
  or on a command line). About 95 s.
- Import demo: docs/demo/ (a fictitious amendment of SYN-IRA/REG/2025/03 changing Regulation 14(5) and adding 14(6),
  and the exact rows in its README). The 15-minute demo: docs/demo/demo-script.md (story order, what to click, see
  and say; recording a backup video); the manual run-through role by role: docs/demo/checklist.md. e2e/demo-story.e2e.ts runs the demo script step by step with two browser
  contexts (Reviewer A and B), incl. the import exactly as the README writes it, and checks the README's rows are in
  the document verbatim.
- AI runs (/ai-runs): per model version (runs, suggested, pending / approved / rejected, approved of decided with
  counts, synthetic labelled; from every run via the shared ALL_RUNS_KEY cache entry) and the paged run list (model and
  version filters and sort in the address; a version link encodes "+", which a raw address would read as a space).
  Audit precision per model version (approved / decided among audit-flagged suggestions) and the miss rate
  (approved manual / (approved manual + approved AI-suggested) on current requirements; carried-forward and imported
  left out of both; limit: a manual mapping counts as a miss even if the AI never had a chance to suggest the pair),
  from GET /api/ai-metrics (people only; 2 statements; AiMetricsService). Shown only from AiMetrics.MINIMUM_DECISIONS
  = 10 decisions ("Not enough decisions yet (n = ...)", firstLook), labelled a first look, not evaluation evidence;
  decisions are never seeded to fill them.
  Run detail (/ai-runs/{id}): counts, skipped by reason (each reason defined), idempotency key, and the run's
  suggestions with their status now, linked to the mapping. The champion / challenger registry is not shown (open
  item).
- Administration (/admin, admins only; in the menu only for them): Users tab (role and active filters in the address;
  role, active / inactive, locked, wrong passwords, temporary password; create user, change role, deactivate /
  reactivate, reset password, unlock, history) and Service accounts tab (each account with its keys; create account,
  create key, revoke). Every action goes through a dialog that says what happens (ConfirmDialog); own row: no
  deactivate, no reset; service accounts: no reset, fixed role; refusals (last-active-admin, not-allowed-on-self,
  too-many-active-keys, ...) explained by ProblemAlert. Temporary passwords and new keys appear once (SecretDialog:
  copy button, "won't be shown again"), are fetched outside the query cache and dropped from state when it closes;
  the responses carry Cache-Control: no-store (AuthenticationFlowTest).
- Change password: the rules checked while typing (12-64 characters, at most 72 UTF-8 bytes, not the email, not the
  current one; the demo password only on the server), the forced change says why and offers Log out, and after a
  change the login page says "Password changed: log in again".
- CSP: the app's pages allow no inline script or style. Mantine runs with withCssVariables={false} and
  withGlobalClasses={false} (both come from its static styles.css; default theme, light only); don't use AppShell or
  responsive style props, Grid or SimpleGrid (they insert style elements; use a plain CSS grid in a style attribute),
  and give every Modal lockScroll={false} (its scroll lock inserts one too). Swagger UI's pages (/swagger-ui/**) allow
  inline styles (its bundle inserts a style element); scripts stay 'self' everywhere.
- Before every commit that touches the UI: npm run build:backend, restart the backend, then node scripts/csp-check.mjs
  (installed Edge via Playwright). It visits every screen (login, home, user menu, each queue view, sort menu,
  the first-visit hint, the guide drawer closed and opened at an entry, a definition opened by hover and by keyboard
  focus, approve and reject dialogs - cancelled, no data changes -, a mapping detail with a conflict, change
  password, Swagger UI, dashboard, coverage and a cell's dialog, change impacts and the carry-forward dialog - cancelled
  -, AI evidence with a section opened), lists every CSP violation and every page error per screen and fails the run (exit code 1) on
  any: an uncaught error, the error page, or a failed request (any 4xx / 5xx except the 401 of "who am I" before the
  login). It saves a screenshot of each screen in test-results/screens/ (git-ignored). Report any violation. New screens are added to
  the script in the step that adds them.
- Development: backend on 8080 (.\mvnw.cmd spring-boot:run from core/), then npm run dev in ui/ -> http://localhost:5173
  (Vite proxies /api, /v3, /swagger-ui to 8080: one origin, the Secure cookies work on localhost).
- Built UI in the backend: npm run build:backend (builds and copies dist/ into core/src/main/resources/static/,
  git-ignored), then start or restart the backend -> http://localhost:8080. Hashed files under /assets/ are cached
  for a year, index.html is revalidated (SpaWebConfig).
- End-to-end smoke test: npm run e2e in ui/ (Playwright, installed Edge; ui/e2e/, playwright.config.ts). Needs Docker
  Desktop and the UI built into the backend (npm run build:backend); no backend may be running on its port (18080,
  REGBRIDGE_E2E_PORT). global-setup.ts starts a throwaway postgres:18 container (random passwords), sets it up like the
  backend's database tests (Flyway as the superuser, regbridge_app, docs/db/runtime-role.sql, the seed), runs the real
  backend against it from a copy of core/ in ui/test-results/e2e-backend/ (its own target/, so a development backend
  running from core/target is never touched; mvnw spring-boot:run, -Duser.timezone=UTC: the Windows default zone name
  is refused by postgres:18) and removes both afterwards; never touches regbridge_dev. The tests: a reviewer logs in,
  approves a pending AI suggestion and finds the approval in the mapping's history; Swagger UI loads and calls the API
  under its CSP; the demo script of docs/demo/ step by step (incl. the import: upload, preview, maker-checker,
  confirmation by a second reviewer, change impact, carry forward, the new coverage gap, the accuracy and time figures
  saying "not enough decisions yet"); last, e2e/test-data-figures.e2e.ts makes enough decisions through the API (TEST
  DATA, throwaway database only: an audit-flagged run, three manual mappings, decisions with review times) and checks
  the figures become shares and medians; with REGBRIDGE_CAPTURE_SCREENS=1 it saves docs/demo/screens/ai-runs-test-data.png
  and dashboard-test-data.png under a red TEST DATA banner (the demo script's "what it looks like with enough
  decisions"). No CSP violation or page error anywhere (e2e/watch.ts). About two minutes.
- Checks before a commit that touches ui/: npm run check (typecheck, lint, tests) besides mvnw clean test and pytest.
  src/test/hygiene.test.ts is the SourceHygieneTest counterpart; the coding rules below apply to TypeScript too.

## Coding rules
- Every regex gets a unit test with matching and non-matching examples: Java (Pattern, replaceAll,
  replaceFirst, matches, split) and SQL (~, regexp_replace, CHECKs with patterns).
- Escapes in Java strings are checked after writing (look at the bytes, e.g. od -c): regex whitespace is
  written \\s in Java source (a single \s is a space); never type invisible characters, build them from
  their code point, e.g. (char) 0xFEFF. Tools and shell heredocs have turned escapes into raw characters
  (byte-order mark, tab, line break) and dropped backslashes, more than once.
- SourceHygieneTest scans src/main and src/test and fails, with file, line and column, on invisible or
  control characters (byte-order mark, zero-width and no-break spaces, bidi controls) and on a
  single-backslash \s inside a Java string.

## Working style
- Every session reads docs/handoff.md first (remaining work, current step) and keeps it updated before ending
  (tracked in Git; nothing private goes there)
- Propose a plan before writing code; wait for approval
- Work in small steps: one feature at a time
- Explain design choices briefly (I need to justify them to mentors)
- Write tests for service-layer logic

## Security
- Never hardcode passwords or secrets; read them from environment variables (e.g. DB_PASSWORD)
- Secret scan: gitleaks with .gitleaks.toml (default rules; an allowlist of exactly the documented synthetic values:
  the demo API key and two test-only placeholder passwords, Tmp-7fQx2LmN9pRs4vWc in ui/src/test/admin.ts and
  Temp-abcdefghij23 in ui/src/auth/auth.test.tsx). Dependency scans: OSV-Scanner (pom.xml, package-lock.json),
  npm audit, pip-audit (ai-service venv). Last results and how to repeat: docs/hygiene-report.md. core/pom.xml
  overrides tomcat.version, jackson-bom.version and jackson-2-bom.version with patched versions until Spring Boot
  manages them.
- Keep local config files and .env in .gitignore
- Authentication (Spring Security, package security): people log in with email + password (POST /api/auth/login)
  and get a server-side session (in memory; cookie REGBRIDGE_SESSION: HttpOnly, Secure, SameSite=Lax; 30 minutes
  idle; new session id at login); service accounts send X-API-Key on every request (no session). CSRF for cookie
  requests (SPA pattern): the XSRF-TOKEN cookie's value goes in the X-XSRF-TOKEN header on every POST (GET
  /api/auth/csrf sets it; it changes at login); requests with X-API-Key need none. Every failed login is the same
  401 login-failed (dummy BCrypt check for unknown emails); 5 wrong passwords in a row lock the account for 15
  minutes; at most 10 login attempts per minute per client address (429 + Retry-After). BCrypt cost 12 (tests 10).
  Passwords: 12 to 64 characters, at most 72 UTF-8 bytes, not the email, never the demo password. A temporary
  password (admin create/reset) allows only /api/auth/* until changed (403 password-change-required).
- The dev-only X-User-Id header is gone: it means nothing (401 without a session or key), and the app refuses to
  start while any regbridge.dev-auth.* setting exists (DevAuthRemovedGuard).
- A real AI service key: an admin creates the service account and a key (above) and puts the key into the
  ai-service's environment (REGBRIDGE_AI_API_KEY or its git-ignored .env); it is shown only once and stored only as
  SHA-256. Rotate before it expires (180 days).
- Users are managed by admins (/api/admin/users): never deleted (deactivated); a password reset, role change,
  deactivation or own password change ends the user's sessions (SessionRegistry); a lockout only blocks new logins
  (open sessions stay, so someone typing wrong passwords for a reviewer's email can't log them out); nobody demotes or
  deactivates the last active admin, an admin never deactivates themselves; every change is audited with the admin
  as actor (the audit actor always comes from the authenticated user).
- Role matrix (AccessRules; SecurityMatrixTest holds the same table independently and checks every endpoint found
  in the handler mappings, so a new endpoint fails the build until it has a rule and a table entry):
  - anyone: GET /api/auth/csrf, POST /api/auth/login, /logout, GET /api/environment; any logged-in caller: GET /api/auth/me
  - people (viewer, reviewer, admin): every other GET, including the audit histories (viewers are typically
    auditors), the API docs, POST /api/auth/password
  - reviewers (reviewer, admin): every review write (mappings, applicability, documents, imports)
  - admins: /api/admin/** (users, service accounts, API keys, regulators)
  - service: POST /api/suggestion-runs, GET /api/training-examples(/not-applicable), and of the browse API only the
    five lists it matches against (GET /api/products, /requirements, /artifacts, /mappings, /applicability) plus GET
    /api/suggestion-runs(/{id}) and GET /api/documents/{id}/pages (to propose import sections), and POST
    /api/imports (b4: an ai_suggested batch); never details, histories, reports, decisions or any other write
  - any other /api path: denied (401 anonymous, 403 logged in). The services still check roles for writes, and the
    V3/V5/V8 triggers refuse what a role must never do.
- Trying the API by hand (Git Bash; PowerShell 5.1 strips the quotes inside JSON arguments to curl.exe). curl treats
  localhost as secure, so the Secure cookies work over http://localhost:
  curl -s -c jar -b jar localhost:8080/api/auth/csrf;  T=$(awk '$6=="XSRF-TOKEN"{print $7}' jar)
  curl -s -c jar -b jar -H "X-XSRF-TOKEN: $T" -H 'Content-Type: application/json'
       -d '{"email":"reviewer.a@regbridge.local","password":"RegBridge-Demo-2026"}' localhost:8080/api/auth/login
  T=$(awk '$6=="XSRF-TOKEN"{print $7}' jar)   # the token changes at login
  curl -s -b jar localhost:8080/api/mappings;  curl -s -c jar -b jar -H "X-XSRF-TOKEN: $T" -X POST
       localhost:8080/api/mappings/<id>/approve
  The AI service: curl -s -H "X-API-Key: <key>" localhost:8080/api/training-examples
- Security headers on every response: CSP (default-src 'self', no inline script or style, frame-ancestors 'none'),
  Referrer-Policy no-referrer, Permissions-Policy, X-Frame-Options DENY, nosniff, no-store. The built UI is served
  by Spring Boot from classpath:/static/ (index.html for client-side routes, never for /api/); in development the
  Vite dev server proxies /api, so the browser sees one origin either way.
- Write transactions set the audit actor with set_config('app.user_id', <user>, true)
  (transaction-local, never session-wide: connections are pooled)
- The app's database role (regbridge_app) has no TRUNCATE, DELETE or DDL rights (docs/db/runtime-role.sql).
  A migration that creates another append-only table revokes UPDATE on it itself, guarded so it also runs where the
  role doesn't exist: DO $$ BEGIN IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'regbridge_app') THEN
  REVOKE UPDATE ON <table> FROM regbridge_app; END IF; END $$;

## Current stage
- Spring Boot 4.1.1 project in core/; the schema is Flyway migrations V1 to V15
- regbridge_dev: owned by regbridge_owner, seed data loaded, V1 to V13 applied by Flyway (V14, V15 when a development
  backend next starts); the real database regbridge: V1 to V15 (via Migrate); the app connects as regbridge_app
- Feature 1 done: GET /api/mappings review queue (read-only, single query, tested)
- Feature 2 done: POST /api/mappings/{id}/approve and /reject (human decision, row lock,
  audit actor via set_config, errors as Problem Details RFC 9457; the acting user now comes from the login)
- Tests: database tests run on a throwaway PostgreSQL 18 container (Testcontainers), never on regbridge_dev
- Browse API Part A: GET /api/regulations (+ /{id}), GET /api/requirements (+ /{id}; q = keyword
  search on search_tsv, ranked by ts_rank_cd); GET /api/mappings now returns a PageResponse
- Browse API Part B: GET /api/products (+ /{id}), GET /api/artifacts (+ /{id}; filters productId,
  type, inForceOn = effective <= date < expiration; includeBody=true adds body and attributes to each row,
  same statements; detail has body, attributes as raw JSON, all versions of the code, and its mappings)
- Feature 3 done: POST /api/mappings (manual mapping, 201 + Location; pending; maker-checker;
  current requirement and non-expired artifact by Indian date; duplicate pair = 409),
  GET /api/mappings/{id}; queue DTO now shows createdByName and note
- Coverage and gap report: GET /api/coverage/summary and GET /api/coverage (paged cells);
  one cell per current requirement x product; covered / pending / uncovered (+ reason) as of
  ?asOf (default today in India); regulations not in effect are left out (summary lists the
  upcoming ones); logic in coverage_cells(as_of) (V4, applicability added in V5)
- Audit history: GET /api/mappings/{id}/history (timeline from audit_log only, oldest first,
  plain-language summaries, changed fields; current state from the latest event; deleted
  mappings still answered; 2 SQL statements). Generic AuditQueries.historyById(table, id) ready
  for other tables; a general history endpoint comes later
- Applicability decisions: POST /api/applicability (propose, 201), /{id}/confirm, /{id}/reject,
  /{id}/withdraw (201, a pending withdrawal record); GET /api/applicability (paged; filters
  requirementId, productId, status, kind, active), /{id}, /{id}/history (from audit_log).
  Coverage: status not_applicable, statusIfApplicable, hasApprovedMappings (+ filter),
  applicability = not_applicable / under_review / assumed; summary counts notApplicable,
  underReview and notApplicableWithApprovedMappings; the requirement roll-up skips
  not-applicable cells
- Change impact: GET /api/impacts (paged; filters regulationId, productId, type, state, urgency; each item
  has source, target, progress on the new version, urgency, and for wording changes the old and new
  text with a word-level diff) and GET /api/impacts/summary; POST /api/mappings/{id}/carry-forward and
  POST /api/applicability/{id}/carry-forward (201, pending, linked)
- Regulation import: POST /api/documents (multipart: file, sourceUrl, retrievedAt; 201 / 409 / 413 /
  415), GET /api/documents/{id}, /{id}/content (always an attachment, nosniff); POST /api/imports
  (201, pending, with classification, word diffs, impact and coverage previews), /{id}/confirm,
  /{id}/reject, /{id}/cancel; GET /api/imports (paged; status, regulationId, documentId), /{id},
  /{id}/history. Limit regbridge.import.max-document-bytes (default 20 MB)
- Suggestion intake: POST /api/suggestion-runs (service account only; 201 with one result per
  suggestion, 200 for an idempotent retry), GET /api/suggestion-runs (paged; model, modelVersion),
  /{id} (run + its mappings with their current status). Queue, mapping detail and history show the
  rationale, flags and run (model + version)
- Training examples (service account only): GET /api/training-examples (paged; decided mappings with the
  exact requirement wording and artifact version they were decided on, incl. superseded wording and old
  versions; familyId = first wording of the requirement, for leakage-free evaluation; filters status,
  decidedAfter; sort decidedAt) and GET /api/training-examples/not-applicable (confirmed decisions, withdrawn
  ones marked; a withdrawal doesn't change decidedAt, so refetch this list in full). Queue sort key
  uncertainty = 0.5 - |confidence - 0.5| (sort=uncertainty,desc: most informative first); queue items carry
  requirement.id and artifact.id (for the AI service's existing-pair check and for UI links)
- Queue flag filter: GET /api/mappings?status=pending&flag=audit lists only mappings with a flag starting with the
  given text (any of the mapping's flags; matched literally: LIKE wildcards % _ ! in the filter are escaped; trimmed;
  1 to 200 characters, else 400); combines with status, sort and paging; still 1 or 2 statements
- regbridge (real data): the IRDAI master circular's Section 2, 94 requirements with context, proposed by the AI service
  on 1 Nov 2026 (--pdf cross-check clean) and confirmed by the single real reviewer on 5 Nov 2026: 93 found by the
  verbatim check, Para 14.1 signed off (checked at submission by a jar older than the "e--" fix; never re-run, by
  design); backed up and restore-checked
- Feature freeze from 1 Nov 2026 (tag v2.0-demo): only fixes for anything that breaks the demo. The product import
  (ICICI Elevate) was dropped for the deadline: docs/limitations-and-next-steps.md, "Next step: product import"
- Spring Security step 2: session login (POST /api/auth/login, /logout, GET /api/auth/me, /csrf, POST
  /api/auth/password), lockout and per-address login limit, CSRF, security headers, the UI served from the same
  origin; user management (GET/POST /api/admin/users, GET /{id}, POST /{id}/role, /deactivate, /reactivate,
  /reset-password, /unlock); API-key authentication for service accounts (the ai-service sends REGBRIDGE_AI_API_KEY);
  dev-auth removed
- Spring Security step 3: service accounts and API keys (admins): POST /api/admin/service-accounts (role service, no
  password), POST /api/admin/service-accounts/{id}/api-keys (label, validDays default 180, at most 365; 201 with the
  full key shown once), GET /api/admin/api-keys (paged; serviceAccountId, status active / expired / revoked; sort
  createdAt, expiresAt), GET /api/admin/api-keys/{id}, POST /api/admin/api-keys/{id}/revoke (final). At most 2 working
  keys per account (rotation: new key, switch the service, revoke the old one); deactivating the account stops all
  its keys
- Time saved: V10 mapping.review_seconds, optional reviewSeconds on approve / reject, the median review time
  (dashboard, /ai-runs)
- Mapping accuracy: GET /api/ai-metrics and the AI runs page's audit precision and miss rate (first look, from 10
  decisions)
- Real data b5: requirement context (V15; headings, cross-references and lead-ins as labelled pieces, checked against
  the document, copied to the requirement, shown above the text, read by the matcher); the splitter's headings rule
  (Para 3's section is only "A prospectus of insurance product shall be legible, ..."; Paras 8 and 15 context only;
  Para 15.2 no longer ends with Para 16's side heading); coverage by characters
- Real data b4: the AI service as maker of import batches (V14; POST /api/imports for the service account; regbridge-ai
  propose-sections --submit with --regulation-id or a new regulation's fields), POST /api/admin/regulators, the
  AI-proposed badge and maker notes in the import UI; docs/real-data/import-circular.md (the first real import, step
  by step). propose-sections also reports the text coverage and a random sample (--sample N)
- Real data b3: GET /api/documents/{id}/pages, the section splitter and regbridge-ai propose-sections (dry run),
  VerbatimCheck preferring the item's page; docs/real-data/sources.md (links and SHA-256 only)
- Real data b1 + b2: document text per page (V11), page images, the verbatim check with sign-offs (V12), corrections
  from OCR (V13); the import UI shows each section's check (badge, page image link, note, sign-off), the document's
  extraction, and asks the confirming reviewer for a reason per section the check could not confirm
- UI step U5b: regulation import (upload, batch rows, preview with word diffs and impact, confirm / reject / cancel),
  the docs/demo/ amendment and its end-to-end test; backend fix: an import item's diff is an empty list, not null, for
  sections other than changed ones (found by the first captured import; the spec said non-null)
- UI step U5a: requirements browse / search and detail with version history (word diffs from the backend:
  RequirementDetail.Version.changesFromPrevious), applicability panel (requirement detail, coverage cell) and the
  queue's "Pending applicability proposals" tab
- UI step U5c: AI runs per model version and per run (/ai-runs, /ai-runs/{id})
- UI step U4: end-to-end smoke test (npm run e2e, above); administration page (users, service accounts and API keys), change-password polish; backend GET
  /api/admin/users/{id}/history (admins; UserHistoryService wording created / role changed / deactivated /
  reactivated / password reset or changed / wrong password / locked / unlocked, from audit_log, one statement)
- UI step U3: dashboard, coverage matrix, change impacts with word diff and carry forward, AI learning evidence
- UI step U2: review queue and mapping detail (above); the spec's schema names made unique and raw JSON fields
  described as arrays / objects (OpenApiSchemaNamesTest); the error page sits inside MantineProvider
- UI step U1: ui/ (React + TypeScript + Vite + Mantine), login, CSRF, GET /api/auth/me, forced password change,
  logout, session-ended handling, ProblemAlert, IST dates; ui/openapi.json + OpenApiSnapshotTest; queue and mapping
  items carry createdById (the UI disables approve/reject on one's own mappings); asset caching
- Spring Security step 4: the role matrix (AccessRules, one rule per endpoint, deny by default), SecurityMatrixTest
  (every endpoint x anonymous / viewer / reviewer / admin / service), API docs (springdoc 3.1.1: GET /v3/api-docs,
  /swagger-ui.html; logged-in people only; each operation lists its allowed callers)
- AI service step 2: ai-service/ with retrieval, cold-start ranker, flags, rationale, CLI (suggest, explain)
- AI service step 3: learning loop (train, evaluate, models; calibration, champion/challenger, exploration)
- AI service step 4: learning demo world (docs/synthetic-data/learning_demo.py -> learning-demo.json via
  generate_synthetic.py --learning-demo; SYNTHETIC, known answers, never loaded into a database), offline simulation
  (regbridge-ai simulate; ai-service/scripts/learning_report.py writes simulation-output/simulation.md, the only
  committed simulation output), the fix (audit sample + prior-anchored training); the gold evaluation (2026-10-31:
  evaluate --gold, the gold world, report section 5, its columns defined in the AI evidence guide)
- Later: real-time data sources for IRDAI regulations and artifacts

## Open items
- Development and the demo still run Flyway inside the app with the owner's credentials (FLYWAY_USER /
  FLYWAY_PASSWORD). The real instance no longer does (Migrate as a separate step, REGBRIDGE_FLYWAY_ENABLED=false);
  a deployment would do the same everywhere.
- regbridge_dev and regbridge live in one PostgreSQL cluster, so the roles regbridge_owner and regbridge_app (and
  their passwords) are shared: the environments are kept apart by DB_URL, EnvironmentGuard (the data kind) and
  separate users, not by database credentials. Separate roles per environment would need the migrations' role names
  (REVOKE ... FROM regbridge_app) made configurable, or a second cluster.
- No email-based password reset (there is no mail server): an admin resets a password and passes on the temporary
  one. Self-service reset by email needs a mail service, signed single-use tokens and rate limits.
- Before any deployment: serve over HTTPS only (the cookies are Secure; browsers make an exception only for
  localhost) and add HSTS at the proxy.
- Section sorting is text-based: "Regulation 10" sorts before "Regulation 2" (PostgreSQL text
  order). Natural ordering needs a parsed sort key (e.g. a generated column); not done yet.
- A rejected requirement + artifact pair can't be proposed again (one mapping per pair, and
  decisions are final). A deliberate "reopen" feature (new migration + audit trail) is needed later.
- Service accounts use a hashed, rotatable API key (X-API-Key). OAuth2 client credentials (a short-lived JWT with
  a scope like suggestions:write, the backend as resource server) would be stronger; it needs an authorization
  server.
- Sessions and the login rate limit are in memory, per app instance: a restart logs everyone out, and more than
  one instance needs shared sessions (e.g. Spring Session JDBC) and a shared limit. The rate limit uses the TCP
  peer address and never X-Forwarded-For (server.forward-headers-strategy: none, pinned); behind a reverse proxy,
  switch to NATIVE with server.tomcat.remoteip.internal-proxies naming exactly that proxy.
- AI accuracy per model version: the UI shows approved vs rejected per version and run (/ai-runs), a first look
  that depends on review order; confidence calibration on real decisions is not shown (the audit-sample evaluation
  runs in the ai-service: regbridge-ai evaluate).
- The AI's model registry (which model is champion, which are challengers, retired or rejected, and why) is not
  visible in the app: it lives in the ai-service's model directory (REGBRIDGE_AI_MODEL_DIR; regbridge-ai models). The
  app sees only the model name and version each suggestion run reports. Showing it needs the ai-service to report
  its registry to the backend (e.g. with each run, or a small endpoint).
- Applicability is recorded only where a reviewer confirmed "not applicable"; every other pair is
  still assumed to apply, so "uncovered" can include pairs nobody has assessed yet.
- coverage_cells(as_of) and change_impacts(today, days) compute every row, then callers filter and page:
  fine for thousands of cells; with large real IRDAI data it may need a precomputed (materialized)
  table or incremental refresh.
- Before importing any real IRDAI document: check IRDAI's terms of use and get the copyright position
  confirmed (storing copies, quoting verbatim text internally); keep imports to regulations, circulars
  and guidelines (no orders naming individuals) until then.
- Amendments that take effect later than their confirmation: new wording becomes current when the
  import is confirmed; per-section effective dates are not modelled yet.
- The verbatim check compares with the document's extracted text; a passage that has both a word split at a line end
  and a genuinely hyphenated word at another line end is reported not found (the reviewer signs it off). HTML documents
  have no extracted text (not_checked).
- Real documents larger than 20 MB: the limit stays 20 MB until needed (a 91 MB scanned copy of the master circular
  was replaced by a 1.9 MB born-digital one). If needed: 128 MB with streamed uploads and cached page images.
- Swagger UI and /v3/api-docs are on for every logged-in person now (useful while building). In a real deployment
  turn them off (springdoc.api-docs.enabled=false, springdoc.swagger-ui.enabled=false) or allow them to admins only
  (AccessRules), so the full map of the API isn't handed to every user.
- The UI is built and copied by an npm script (npm run build:backend); a Maven profile (e.g. -Pui with
  frontend-maven-plugin, Node downloaded into target/) would make one command build the jar with the UI. Not done.
- Cut from the UI to fit U5 into about two days (2026-10-20; the API has them all, usable via Swagger UI):
  - Regulation import: creating a NEW regulation from an import (the UI does only a new version of an existing one;
    POST /api/imports with newRegulation works), the renumbering field (matchRequirementId), the coverage preview
    (the UI shows the impact preview only), and the import's history dialog (GET /api/imports/{id}/history).
  - Applicability: the full /applicability list with filters (status, kind, active, requirement, product); the UI
    has only a "Pending applicability proposals" tab in the review queue (pending, no filters) and the actions on the
    requirement detail and the coverage cell.
- The UI bundle is one file (about 880 kB, Vite warns above 500 kB); split by page (dynamic import) once there are
  more pages.
