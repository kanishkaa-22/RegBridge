# RegBridge handoff (read first, keep updated)

Every session reads this file first and updates it before ending (what was done, what is next).
Tracked in Git (project planning only; nothing private).

Last updated: 2026-10-25

## State
- Commits (all pushed): ad0573a guide redesign; 772fc4f U4 steps 1-3; db4a117 U4 E2E;
  a3bc1ff not-allowed buttons explain themselves; 53f74aa handoff; 76dd8c5 U5c AI runs; 76473bd cuts in Open items;
  45e2220 U5a; 1e22ca3 handoff; 6e9d18e U5b. Pushed after every commit (user's standing request).
- UI steps U1-U5 + guide redesign done; backend Spring Security steps 1-4, V1-V9; AI service steps 2-4.

## Decisions 2026-10-20 (user)
- Push after every commit (standing). Cuts accepted: import = new version of an existing regulation only, no
  renumbering field, impact preview only, no import history dialog. U5a: no full /applicability page; instead a
  minimal "Pending applicability proposals" tab in the review queue (pending only, no filters, linking to each
  decision); propose / confirm / reject / withdraw / history on the requirement detail and the coverage cell dialog.
  All cuts are in CLAUDE.md Open items.
- Order: U5a, then U5b with docs/demo/ (an amendment changing one section and adding one, with the exact batch rows).
  If U5b isn't finished within its estimate (1.5 days, less after the cuts), stop and tell the user: the import demo
  then goes through Swagger UI.
- Full backend tests with the next Java change; before the last U5 commit run everything: mvnw clean test, pytest,
  npm run check, the screen check, npm run e2e.

- 2026-10-30: the real instance failed to start with Hibernate's "Schema validation: missing column [context] in table
  [requirement]" instead of SchemaGuard's message (the guard ran after all beans; the EntityManagerFactory validates
  while it is created). Fixed: SchemaGuard checks when created and the EntityManagerFactory depends on it (BeforeJpa);
  SchemaBehindFailureAnalyzer prints one sentence + what to do; Flyway's second line (its ignoreMigrationPatterns advice)
  dropped. Reproduced on a throwaway database left at V14: before, "missing column"; after, the APPLICATION FAILED TO
  START block. The user has migrated the real database to V15.

## Now: feature freeze (1 Nov 2026, tag v2.0-demo); only fixes for anything that breaks the demo
- The real import as reported by the user: stored document checked (one, SHA-256 2356489207c4..., no glued words in
  its pages), dry run with --pdf (94 sections, only the three expected notes), submitted, reviewed and confirmed, then
  a backup taken and restore-checked.
- Read-only check of regbridge (1 Nov, about 22:00 IST) does NOT match that: the AI-proposed batch (submitted 18:21
  IST, 94 items) is still **pending**; 0 requirements, 0 regulations, 0 sign-offs; nothing in the audit log after
  18:21. 93 items found, 1 not_found: Para 14.1 ("e-proposal" vs the PDF's "e--" / "proposal" line-end break),
  because the running real instance's jar (built 15:15) predates c4bb09f (15:54), which fixed exactly that. A fresh
  build differs from that jar only in VerbatimCheck. Confirming needs the confirmer's sign-off for Para 14.1.
  Active people in regbridge: an admin and a reviewer (created 25 Oct; never deactivated per the audit log), so the
  single-operator banner does not show; no newonline@gmail.com account exists or ever existed in either database.
  Nothing was changed; the user decides.
- 5 Nov: the user restarted the real instance on the current jar (its VerbatimCheck finds Para 14.1 on page 143,
  checked read-only against the stored pages), deactivated the second reviewer, and confirmed the import at 09:07 IST
  with a sign-off on Para 14.1 (reason: page 143, lines 12-13, "e-" plus a line-break hyphen); backup taken and
  restore-checked. Read-only check after: 94 requirements, 93 found automatically, 1 sign-off, one active
  person (single operator). Confirmation never re-runs the check (ImportService.confirm reads the stored status;
  import_item_fixed): docs/limitations-and-next-steps.md section 7. Pages 138-151 are all of Section 2 (Chapter I on
  138, Chapter VIII on 149, Chapter IX's repeal list 150-151, Schedule A from 152).
- Stored source URLs: the regulation's url is the circular's page (irdai.gov.in/document-detail?documentId=5625747);
  the snapshot, the document and every requirement use the PDF's download address entered at upload (ends
  "download=true", plus #page=n on the requirements), so a click may download instead of opening the page. Not changed
  (the demo script says not to click it live).
- The glued words of the earlier dry run were in that run's output only, never in the stored pages: an unexplained
  one-off, covered by the --pdf cross-check (docs/limitations-and-next-steps.md).
- The product import (ICICI Elevate) is dropped for this deadline and written up as the next step in
  docs/limitations-and-next-steps.md; no feature/product-import branch was made.
- ai-service/dryrun.txt (the user's real dry-run output) is not in Git and must never be: it holds the circular's text.
- Final verification on v2.0-demo (1 Nov): mvnw clean test 670 passed; pytest 203 passed (2 deselected: model);
  npm run check 204 passed; npm run e2e 6 passed; csp-check (throwaway database + backend) no CSP violations, no page
  errors. Docs only after the tag: demo-script.md step 7 (real data, 3 min, by hand) and checklist.md section 7.
- Demo risks (not fixed, freeze): the UI shows the Source line but no wording acknowledging IRDAI as the source; the
  requirements list shows no total (say "94" from the import); the real environment has no product, so its coverage
  and dashboard figures are empty; Docker Desktop must run for the E2E and screen check (it stops when the machine
  sleeps).
- One start command per environment (docs only, 1 Nov): run-instance.ps1 -Environment synthetic / real, both
  building from the current code (no -SkipBuild, no spring-boot:run in the demo docs; reset-demo.ps1's closing hint
  says the same). Both commands tested from c8ab4f4 against a throwaway PostgreSQL with a scratch LOCALAPPDATA:
  synthetic migrates to V15, demo login 200, switch link to real; real validates without migrating, dataKind real,
  demo login 401. The synthetic instance jar was replaced by that build (the 25 Oct one had the old UI). The dry run
  in demo step 7.3 is shown from its saved output, never run live.

## 1 Nov: verbatim bug report on the circular dry run (before the product-import branch)
- The user's dry run showed joined words (Para 2 "fairlyat", 2.3 "andare", 3.11 "(with-profits)or", 5.1
  "insuranceproducts", 6.2 "acknowledgementsissued", 7 "thesolicitation", 7.6 "clearlyspelt", 25.2 "shallalso", 26.4
  "inMaster") and 14.1 "e-- proposal". Here, on the file in RegBridge-real-sources (SHA 2356...8b00e), none of the joins
  appear: not with PDFBox directly, not with the real instance's jar, not through the API path (upload + page API +
  propose-sections on a throwaway database). The PDF has explicit space glyphs at each of them. Open: where the user's
  joined text came from (the stored document in regbridge: its SHA-256 and whether its page text has the joins; queries
  given to the user). "e--" was real: the PDF prints "e-" plus a line-end hyphen.
- Fixed regardless: splitter drops a line-end hyphen after a hyphen (noted); VerbatimCheck tries it joined; tests prove a
  missing space is a verbatim difference and that words drawn apart without space glyphs keep their spaces; the
  pdftotext cross-check (propose-sections --pdf); --json output ASCII. Dry run again: 94 sections, 250 context pieces,
  all found; one cross-check warning ("non-participating", pdftotext drops the hyphen). "JUDCIAL" in Chapter VII's
  title is IRDAI's own typo: kept.

## Deadline 3 Nov 2026 (user, 1 Nov): v2.0-baseline, one timeboxed branch, then feature freeze
- v2.0-baseline (annotated tag on main, 1 Nov): the fallback demo version. Checks on it: backend clean test 668, pytest
  198, npm run check 204, E2E 6 of 6, screen check (same UI build, 31 Oct) no CSP violation, no page error.
- 2 Nov, branch feature/product-import, timeboxed until 8 pm: minimal product import of the ICICI Elevate policy
  wording only (no CIS or prospectus); the AI service is the maker of the product import batch; reuse the regulation
  import machinery (batch, verbatim check, context, sign-off, history); one artifact per benefit, exclusion (by IRDAI
  code) and condition, codes from the document's own numbering; definitions one artifact; annexures left out; no new UI
  screens (start via Swagger, review on the existing import pages); product ICICI-ELEVATE, UIN ICIHLIP27057V062627,
  effective date = the date printed on the wording, marked approximate; a step-by-step guide for the real database.
  At 8 pm report whether the full chain works on real data (AI proposes wording sections -> the user confirms -> AI
  suggests mappings to the circular -> the user approves -> coverage shows covered). The user decides on merging; if
  not merged, product import goes into the limitations document as the next step.
- Then feature freeze: only fixes for anything that breaks the demo. A bare "continue" is never approval of new scope.
- The gold evaluation stays as synthetic evidence, labelled as such.

- 2026-10-31 gold evaluation (the plan of 2026-10-30, with the recommended options): regbridge-ai evaluate --gold
  (learn/gold.py, tests/test_gold.py), the gold world learning-demo-gold.json (D5: a CIS per product restating 40% of its
  duties, so 29 of 58 held-out cells have two right artifacts; D6: near-copies), report section 5, guide entries for its
  columns. Runs 1-4 of the report reproduce exactly (only the timing line changed). Result: P@1 1.000 and R@5 1.000
  for every version, P@3 at its ceiling 0.500 (cold start 0.494): within a cell the right artifacts always rank first
  even here, so ranking within a cell doesn't separate the models; AP, Brier and the threshold shares do (champion
  2+anchored: AP 0.937 against the cold start's 0.907; 100% of its confident suggestions right against 91.0%; correct
  above its threshold 82.6% against 61.9%). Harder still would need near-copies that are not textual copies (real data).

## Now: b5 (requirement context) done; next: the user imports the circular (docs/real-data/import-circular.md), then phase (c)
- b5 (approved 2026-10-28 with: headings are context, never section text; cross-references kept as "refers to"
  pieces; Paras 8 and 15 context only; the whole context chain; context checked word for word): V15 import_item and
  requirement context (labelled pieces, CHECK context_pieces_valid, fixed); import API context per item, verbatim-checked
  (a piece not found = not_found with a note, needs a sign-off), copied to the requirement at confirmation; context on
  the requirement list / detail, the mapping's requirement side and training examples; UI ContextBlock (requirement,
  mapping and import detail; compact line in the queue and requirements list); splitter: heading rule (own line or up to
  a colon / dash; at most 12 words, no verb of duty or being), cross-references out of headings, lead-ins (open ones
  belong to the items), a paragraph a section only if it states a duty; side headings use the same heading test (fixed:
  Para 15.2 ended with Para 16's side heading "General Principles governing issuance of life, General and Health
  insurance policies"); coverage counts characters. Matcher: BM25 / glossary / scope on context + text, sentences
  embedded with their context, figures and the quoted sentence from the text only; scope knows "insurance products /
  business", "carrying on" and the line life (Paras 4 and 5 now flag possible_scope against a health product).
- On the circular (scratch only, deleted): 94 sections, 250 context pieces, all found by the backend's VerbatimCheck on
  the PDF; 76.7% of the characters in sections, 1,420 in context, 492 numbering and punctuation; leftovers: the
  "Section 2" title and Chapter IX.
- Checks: backend clean test 665; pytest 191; npm run check 204 (fixtures recaptured on a throwaway database with the
  seed: requirement and mapping fixtures gain context; import fixtures from the E2E); E2E 6 of 6; screen check no CSP
  violation, no page error; live on 8091: the demo amendment proposed by the AI with headings as context, confirmed in
  Edge, the requirement page showing its context.

## Before: lead-in context for list items (b5, plan proposed 2026-10-28)
- 2026-10-28 (user): the 10 samples are exact against the PDF, but list items aren't self-contained (Para 3.3 is
  "extent of insurance cover."). Wanted: each list item's lead-in stored as context (shown in the UI, used by the
  AI matcher), never part of verbatim_text; a lead-in that states its own duty is also a section of its own.
  Measured on Section 2: Paras 2, 3 and 7 are already sections (their lead-ins are inside their text; their items
  lack it). 13 numbered paragraphs are context only (1, 4, 5, 6, 6.1, 12, 13, 14, 16, 17, 24, 25, 26): 430
  characters, 2.1% of the text, 11.5% of the 18.1% outside sections (the rest: Chapter IX 13.7%, chapter headings
  and titles 1.7%, side headings 0.4%, the Section 2 title 0.3%). Ten are headings; 6.1, 16 and 25 are bare lead-ins
  ("Every insurer shall ensure that:"). Paras 8 and 15 are sections by the 8-word rule but are only a lead-in and a
  heading.
- Later (user): Paras 4 and 5 apply only to life insurance: not applicable for ICICI Elevate; good applicability
  examples.

## Before: real data, phase (b) done with b4; phase (c) next (needs the Elevate effective date from the user)
- b4 (2026-10-27): the AI service as maker of import batches. V14 (import_batch.origin, ai_suggested <=> service
  maker; the service never a checker; item origin = batch's; import_item.maker_note), POST /api/imports for the
  service account, regbridge-ai propose-sections --submit, POST /api/admin/regulators (added: a real database has no
  regulator, so the circular couldn't be imported as a new regulation otherwise), UI: AI-proposed badge, maker notes,
  cancel refused for AI batches (reject instead), the document id after upload. docs/real-data/import-circular.md is
  the user's step-by-step for the first real import (migrate to V14, IRDAI regulator, upload, dry run, submit,
  check, confirm). On Section 2 the splitter notes two kept line-end hyphens, "Quasi-Judicial" and
  "non-participating": both genuinely hyphenated, so no rejection is expected.
- b4 checks: backend clean test 659 passed; pytest 181; npm run check 203; E2E 6 of 6 (import fixtures recaptured:
  origin, makerNote); screen check on a throwaway database (port 8091): no CSP violation, no page error. Live over
  HTTP there: the demo amendment uploaded by Reviewer A, propose-sections --submit with the demo API key created a
  pending ai_suggested batch (3 sections, all found), a second submit got 409 import-pending-exists, the service's
  confirm got 403; in Edge, Reviewer A could confirm it and Cancel was blocked with its reason.
- Not in b4: product import batches (phase c; the same origin rule will apply), retiring sections from an AI batch (a
  reviewer's call), a UI for regulators (Swagger UI for now).

## Before: real data, phase (b); b1-b3 done, coverage check added, b4 next, then phase (c)
- 2026-10-27 decisions (user): b3 approved. Before b4: a text-coverage check in propose-sections (done: on Section 2,
  81.9% of the characters inside proposals, 854 characters headings kept as context, leftovers only the "Section 2"
  title (54) and Chapter IX's repeal list (2,821), i.e. every line of Chapters I-VIII accounted for; a side heading over
  a heading-only paragraph ("Ombudsman Awards" over Para 25) was dropped from its sub-paragraphs' context: fixed).
  --sample N prints random proposals for the user to check against the PDF.
  - Section 1 of the circular (Parts A-C) is left out by deliberate scope choice: it is the policyholder-facing summary
    of Section 2's duties; importing it would duplicate requirements.
  - Phase (c): b4 first. One artifact per clause, codes from the document's own numbering (PW-B34.1.1, PW-EXCL01,
    CIS-07); definitions one artifact for now. Policy wording and CIS as form; the prospectus left out of the first
    slice (it duplicates the wording). Product code ICICI-ELEVATE; the effective date comes from the user.
  - Second reviewer: none. (Corrected 2026-10-28: the account named earlier was the user's own second account; the
    user removes it, i.e. deactivates it, as users are never deleted.) The user is a single operator: maker-checker
    stays on, so AI-proposed imports (the AI is the maker) can be confirmed, manual mappings and applicability
    decisions can't. Never use two accounts of one person to satisfy maker-checker.
- 2026-10-27: product decided: ICICI Lombard Elevate (retail health, indemnity), UIN ICIHLIP27057V062627, policy
  wording (111 pages), CIS (16), prospectus (70); none encrypted (extraction allowed; checked); hashes match
  sources.txt; the Care files moved to unused. The circular's download link is on irdai.gov.in (confirmed).
  docs/real-data/sources.md has the links and hashes. Second reviewer named "reviewer2, reviewer2@example.com" (an
  example.com address: probably a placeholder; the user creates accounts).
- b3 done: GET /api/documents/{id}/pages (people + service), ai-service sections.py + propose-sections (dry run),
  VerbatimCheck prefers the item's page for repeated text (found on the circular: Para 22 appears in Section 1 too).
  Tuned on the circular in scratch only: Section 2 (pages 138-151) gives 96 proposals, 96 found on their page. Section 1
  (Parts A-C) not proposed: its numbering repeats; a decision for the user.
- UI tests on a busy machine: the full suite timed out in 21-28 tests in 2 of 3 runs (Vitest ran 17 files at once on
  this 18-thread machine, each with its own jsdom, beside a busy Chrome). maxWorkers 4 in vite.config.ts: 3 of 3 runs
  passed in 57-88 s (faster than before), the slowest test 5.4 s. Typed inputs now go in one event in five test files
  (src/test/fill.ts).

## Before: real data, phase (b); b1 (text extraction, page images) and b2 (verbatim check) done, b3 next
- Phase (a) done by the user (2026-10-25): real instance with the REAL badge, switch links both ways, demo
  credentials refused there, the real admin, the AI service key in .env.real.
- Sources (D:\Desktop\RegBridge-real-sources, never in Git): the master circular is now a 1.9 MB text-based copy
  (203 pages, bilingual: about 89 pages Hindi, then about 104 English; no OCR, not encrypted). Its metadata names a law
  firm (Cyril Amarchand Mangaldas, Word PDF maker, 17 Jan 2025): confirm the download link is on irdai.gov.in or
  policyholder.gov.in before importing it. The insurer files are still the old Care Supreme ones (copy/extract NOT
  permitted; print allowed); the user is choosing a product whose wording permits extraction and will send new files.
  Before reading any new PDF: check only its permission flags and tell the user.
- Answers (2026-10-25): verbatim = the text as printed on the official page; OCR errors corrected against the page
  image, recorded per item ("corrected from OCR", who). The no-extraction flag is honoured. Labels "Para 12.3", "Para
  8(ii)"; annexure tables left out of the first slice. If no born-digital copy existed: limit 128 MB, uploads streamed,
  page images cached (not needed now; Open items). Second reviewer: still the placeholder in the user's message.
- b1 + b2 built: V11 document_page + extraction at upload (DocumentText, PDFBox 3.0.8), page images (PageImages,
  GET /api/documents/{id}/pages/{page}/image), V12 verbatim check (VerbatimCheck) with sign-offs (import_item_check) and
  the confirm rule, V13 corrections from OCR; UI: import detail (verbatim column, page image link, extraction line,
  sign-off reasons in the confirm dialog), new import (extraction after upload, "Corrected from OCR" per row on OCR
  documents); guide entries. Tried on the real circular in memory only: 203 pages in 2.4 s; a typed paragraph found on
  page 142, a changed figure reported with the differing words, paragraphs over page breaks found across the repeated
  footer and header.
- 2026-10-26: the user fixed DB_PASSWORD (and pgpass) and migrated regbridge (V11-V13); both instances start.
  The intermittent UI test was "a second reviewer confirms it; a rejection needs a reason; a stale import is explained"
  (imports.test.tsx): it timed out at 20 s in 2 of 5 full-suite runs (about 6.3 s alone; typing a 42-character reason
  key by key into an auto-growing textarea, slowed further by parallel test files on this low-memory machine). Fixed by
  filling long inputs in one event (fill: click + paste) in that test and the two slowest import tests; the limit
  stays 20 s. Then 8 of 8 full runs passed. Slowest now: requirements.test.tsx search (10.1 s worst), admin create-user
  (8.1 s), carry forward (7.1 s), queue reject reason (7.1 s): same typing pattern, not failing.
- Notes for the user: V11-V13 are applied to regbridge_dev (by a test backend). The real instance must be migrated
  (Migrate, then runtime-role.sql) before it is started with the new jar: SchemaGuard refuses otherwise. regbridge_app's
  password no longer matches the DB_PASSWORD variable (a backend started with it is refused by PostgreSQL); the real
  instance that is running was started before that. The screen check therefore ran on a throwaway database with the
  seed (port 8091), not on regbridge_dev.

## Before: real data, phase (a) real environment setup (approved 2026-10-25 with additions); a1-a4 done, a5 (setup.md) ready for the user
- Freeze lifted for real-data work. Tag v1.0-demo (annotated, on f2f1d24) pushed: the demo version stays recoverable.
- Decisions (user, 2026-10-25):
  - Starting regulation: IRDAI Master Circular on Protection of Policyholders' Interests (2024). Product: one
    insurer's policy wording + CIS / prospectus for one product (the user chooses and downloads them). Third-party
    files only in the real database, never in Git; commit only source links + SHA-256 (docs/real-data/sources.md).
  - Two environments (same app twice, own users), badge from data_kind, "Switch environment"; separate hostnames
    (synthetic.localhost / real.localhost) + a session cookie name per environment; JVM in UTC; an admin "add
    regulator" action; PDF extraction in the backend (PDFBox).
  - Acknowledgements, word for word: Source: Insurance Regulatory and Development Authority of India (IRDAI),
    "<title>", <URL>, retrieved <date>. Reproduced verbatim. / Source: <insurer>, "<title>" (UIN <UIN>), <URL>,
    retrieved <date>. Reproduced verbatim for internal analysis only. IRDAI material marked third-party copyright is
    excluded. Insurer documents: internal use only, pending the mentor's confirmation (store none until confirmed).
  - Claude may read both documents (public, no personal data); tune the section splitting on the real circular.
  - Reviewers: (i) the user is asking for a second real reviewer (name + email to follow); (ii) the AI service
    becomes the maker of AI-proposed import batches (a narrow migration: the service account may create regulation
    and product import batches with origin ai_suggested and nothing else; never confirm, reject or cancel). Maker !=
    checker everywhere; until a second reviewer exists, manual mappings and applicability decisions stay
    unconfirmable and the single-operator banner says so.
  - Scope: (a) in full; (b) extraction, verbatim check, section splitting, new regulation, source acknowledgement
    (renumbering, coverage preview, history dialog optional); (c) in full, reusing the splitting for the insurer's
    clauses; (d) watcher last, droppable; then (e).
- Phase (a) plan: a1 environment endpoint + badge + switch link + single-operator banner + start-up guard; a2 cookie
  name per environment, hostnames, UTC; a3 Migrate tool (Flyway as the owner, separate step), real instance without
  Flyway checking the schema version, run-instance.ps1 (npm run build:backend first, then the jar), backup script
  (pg_dump as the owner, timestamped, outside the repo) + one tested restore into a throwaway database; a4 AI service
  per environment (REGBRIDGE_AI_ENV_FILE, REGBRIDGE_AI_DATA_KIND checked against GET /api/environment,
  models/<kind>); a5 docs/real-data/setup.md, run by the user (passwords and keys typed only by the user).
- a1 done (575f880): GET /api/environment, EnvironmentGuard, the badge / link / banner, dashboard guide entries.
- a2 done: REGBRIDGE_SESSION_COOKIE (SessionCookieNameTest), the E2E proves two hostnames keep two sessions, UTC
  (pom jvmArguments, the real instance refuses another zone, BusinessDateTest); the time-zone Open item is closed.
- a2 committed as 3a1188f.
- a3 done: Migrate, SchemaGuard, REGBRIDGE_FLYWAY_ENABLED; docs/real-data/ run-instance.ps1, backup-real.ps1,
  restore-check.ps1, common.ps1. Tried end to end on a throwaway "real" postgres:18: Migrate (wrong confirmation
  changes nothing; V1-V10 applied; rerun "Nothing to do"; regbridge_dev refused), backup (refused inside the repo),
  restore check PASS (and FAIL on tampered counts), run-instance real (UI built into the jar, Flyway off, guards
  passed, /api/environment real, REAL badge and switch link in Edge). Found and fixed on the way: exec:java runs in
  Maven's JVM with the Windows zone Asia/Calcutta (Migrate now sets UTC itself); cmd.exe didn't find mvnw.cmd in the
  current folder (run by full path). Noted: one cluster, so the two environments share the roles' passwords (Open
  items). The E2E then showed the guards running after the web server had started (a refused start could still
  answer for a moment): both now run before it takes a request (SmartInitializingSingleton), and SchemaGuard checks
  only where Flyway is off (where the app migrates itself, the app's role can't even read flyway_schema_history on a
  first start).
- The machine was paging (27.8 of 31.5 GB committed) during the a3 checks: the first /v3/api-docs took 15-20 s
  instead of 3-5 s, so AuthenticationFlowTest (10 s) and the E2E's Swagger UI wait (20 s) timed out. Not a
  regression (same with the guards moved back). Per the user: only an explicit warm-up of the first API-docs
  request may take 60 s (AuthenticationFlowTest, SessionCookieNameTest, the E2E's Swagger UI test); every other
  request and wait, including the docs assertions themselves, keeps its normal timeout, so real slowness still fails.
- a4 done: REGBRIDGE_AI_ENV_FILE, REGBRIDGE_AI_DATA_KIND checked against GET /api/environment before anything is
  read, models/<data kind>, .env.real.example; pytest 164.
- a3 committed as 95e8277, a4 as 2bc9115.
- a5: docs/real-data/setup.md written; the user follows it (database marked real, Migrate, first admin, both
  instances, reviewer accounts, the real AI key in ai-service/.env.real, backup + restore check PASS). Then phase (b).
- Checks at the a3/a4 commits: backend 607, pytest 164, UI 195 (one run had 1 failed test plus 2 unhandled errors,
  name lost to an output filter; the rerun of the same code passed 195/195: intermittent, watch for it), E2E 6/6.

## Before: last features before code freeze (approved 2026-10-22 with changes); steps 1-4 done
- User's changes: miss rate = approved manual / (approved manual + approved AI-suggested), carried-forward and
  imported excluded, limit labelled; review time counts only visible time (Page Visibility API), timed only on the
  mapping detail page; the limitations note the duration is browser-reported (indicative, not tamper-proof); minimum
  10 for all three figures, a first look; never seed decisions; the E2E saves screenshots of the AI runs page and the
  dashboard with enough decisions (throwaway database, labelled "test data"), referenced in the demo script. Code
  freeze on the user's word (evening of 2026-10-23), whatever is done; unfinished items go into the limitations doc.
- Step 1 (accuracy) done: GET /api/ai-metrics (2 statements, people only), audit precision column and miss rate on
  /ai-runs, firstLook(); after the user's reset both read "Not enough decisions yet" (n = 0 / n = 6). Checks:
  backend 578, pytest 159, UI 188, screen check, E2E 4/4.
- Step 2 (time saved) done: V10 review_seconds (+ safety nets), optional reviewSeconds on approve / reject (old clients
  unchanged, implausible = unknown), visible-time hook on the detail page, median with count on the dashboard and per
  model version. V10 is applied on the user's regbridge_dev (by the copy's backend, to capture the fixture). Checks:
  backend 586, pytest 159, UI 191, screen check, E2E 4/4.
- Step 3 (limitations doc) done (bf9dccd): "Real data" and "Measuring time saved" (baseline table to fill in).
- Step 4 (demo script and checklist) done: step 1 / 2 / 6 of the demo script with the median, audit precision, miss
  rate and what to say about small numbers; 72 checks in the checklist; e2e/test-data-figures.e2e.ts (TEST DATA,
  throwaway database) and its screenshots in docs/demo/screens/; demo-story checks "not enough decisions yet". The
  reset script, run from a copy against a throwaway postgres:18, still gives 23 pending, 1 audit item, coverage
  2/20/5/3 and 6 open impacts (V10 applied, no timed decisions). Checks: UI check, E2E 5/5.
- Next: code freeze on the user's word (evening of 2026-10-23); after that only fixes for anything that breaks the
  demo; anything unfinished goes into docs/limitations-and-next-steps.md.
- The user ran reset-demo.ps1 on their regbridge_dev: 23 pending, 1 audit item, coverage 2/20/5/3, 6 impacts (the
  starting state the reset must keep producing).
- In order, commit + push after each, all checks passing: (1) mapping accuracy on the AI runs page (audit-sample
  precision per model version, miss rate = approved manual / all approved for current requirements; "Not enough
  decisions yet (n = ...)"; never fake decisions; guide entries; half a day, read-only); (2) time saved (UI sends the
  review duration with approve / reject, optional; new nullable column; implausible values ignored; median per
  decision with its count on the dashboard and per model version; old clients still work; half a day); (3)
  limitations doc: "Real data" and "Measuring time saved" (a place for the user's manual baseline; indicative);
  (4) demo script and checklist updated for the new figures; E2E still passes. Then code freeze: only demo fixes.

## Before: final phase done (2026-10-22)
- Order (user): (1) reset script - done; (2) demo script (15-minute story + a short section on recording a backup video);
  (3) checklist (role by role, every page, expected results); (4) limitations-and-next-steps doc for mentors (from
  Open items); (5) hygiene: gitleaks first (working tree + full history, allowlist only the documented synthetic
  credentials), then OSV-Scanner, pip-audit, Maven updates: report, fix only trivial safe ones (downloads approved
  from official sources); (6) top-level README, verified lightly (fresh clone in the scratch folder: build, all tests,
  the reset script from that clone; about 3 hours; note in the README what wasn't verified).
- Demo story (user): AI suggests -> review (Reviewer B approves a Regulation 14(5) suggestion; maker-checker shown) ->
  coverage gap -> import changes 14(5) -> change impacts and carry forward -> AI evidence.
- Commit and push after each item, update this file. Ask the user before any reset-script run that needs their
  backend stopped (their backend runs on 8080 against regbridge_dev).
- Item 1 (77741c9, 38bb752): docs/demo/reset-demo.ps1, tested from a copy of the repo against a throwaway postgres:18
  (two runs, about 95 s each: 5 AI suggestions incl. 14(5) SYN-CGL CGL-G01 v1, 1 audit item; both refusals). Not yet
  run against the real regbridge_dev on this machine (needs the user's backend stopped: ask first).
- Item 2 (19e0e9b): docs/demo/demo-script.md (15 minutes, six steps, what to click / see / say, backup video).
  e2e/demo-story.e2e.ts (replaces import.e2e.ts) runs it step by step with two browser contexts; passes. The story
  uses the seed's 14(5) x CVP-G01 suggestion (guideline: 30 days): approved before the import, carried forward
  after it, rejected by Reviewer B (21 days now required) -> 14(5) x SYN-CVP becomes a coverage gap.
- Item 3: docs/demo/checklist.md (66 checks: viewer, Reviewer A, Reviewer B, Reviewer A again as the second
  reviewer, admin, wrong ways in; in data order, starting with the reset). For the user to do by hand (1.5-2 h).
- Item 4: docs/limitations-and-next-steps.md for mentors (from Open items: before deployment, real data, review
  workflow, AI, cut from the UI, housekeeping, and "what is solid"). New there: no manual-mapping form in the UI.
- Item 5: docs/hygiene-report.md. gitleaks: no real secret in history or the working tree (.gitleaks.toml allows the
  demo key and two test placeholder passwords, exact). OSV: Tomcat 11.0.24 (critical), Jackson 3.1.5 / 2.21.5, Vite
  8.3.2 -> fixed by pom overrides (11.0.27, 3.1.7, 2.21.7) and Vite 8.3.4; then 0 findings. pip-audit: Pillow (via
  fastembed, not reachable, major fix) and certifi (fix too new until 2026-11-02) reported, not changed. All checks
  green after the updates (backend 575, UI 184, screen check, E2E 4/4).
- Item 6: README.md (prerequisites, install, the demo database via the reset script, backend, AI service, demo,
  tests, the real-data database), verified in a fresh clone from GitHub in about 25 minutes (sections 2-5 and 8; the
  reset script against a throwaway postgres:18). Found: two slow UI tests over Vitest's 5 s default on a fresh clone
  -> testTimeout 20 s (vite.config.ts), asyncUtilTimeout 10 s (setup.ts). Not verified: installing prerequisites on
  a fresh machine, the screen check, the real-data steps.
- The user's backend (pid 10916, 8080) was gone by 2026-10-22 18:20 (the machine was in standby 14:22-17:29); not
  stopped by me (all stops were by port 8081/8082 or saved PIDs of processes I started).
- Watch out: Python string escapes in edit scripts turned "
" into a carriage return once (38bb752 fixed it); scan
  edited files for control characters.

## Done: U5 (2026-10-20)
- U5b (6e9d18e): /imports, /imports/new, /imports/{id}; docs/demo/ (amendment of SYN-IRA/REG/2025/03: 14(5) thirty ->
  twenty-one days, 14(6) new) with exact rows; e2e/import.e2e.ts runs the demo as written. Backend fix: an import
  item's diff is an empty list, never null (the spec said so; found by the first captured import). Done within its
  timebox, so the Swagger fallback for the import demo isn't needed.
- Final U5 run: backend 575 (clean test in the separate copy), pytest 159, UI 184, screen check clean, E2E 4 of 4.
- The E2E now runs its backend from a copy of core/ (ui/test-results/e2e-backend/). Earlier E2E runs today
  (before 6e9d18e) ran spring-boot:run in core/ and so recompiled into core/target and copied the newest UI there
  while the user's backend (8080, pid 10916, started 15:37) was running from it: the user should restart it.
- Still to do after U5 (user's plan): a full run-through of the whole system, bug fixes, a demo script.

## Decisions 2026-10-20 (user)
- Push after every commit (standing). Cuts accepted: import = new version of an existing regulation only, no
  renumbering field, impact preview only, no import history dialog. U5a: no full /applicability page; instead a
  minimal "Pending applicability proposals" tab in the review queue (pending only, no filters, linking to each
  decision); propose / confirm / reject / withdraw / history on the requirement detail and the coverage cell dialog.
  All cuts are in CLAUDE.md Open items.
- Order: U5a, then U5b with docs/demo/ (an amendment changing one section and adding one, with the exact batch rows).
  If U5b isn't finished within its estimate (1.5 days, less after the cuts), stop and tell the user: the import demo
  then goes through Swagger UI.
- Full backend tests with the next Java change; before the last U5 commit run everything: mvnw clean test, pytest,
  npm run check, the screen check, npm run e2e.

## Now: U5b (regulation import) next, with docs/demo/; U5a done (45e2220), U5c done (76dd8c5)
- U5b timebox: its estimate (1.5 days, less after the cuts). If not finished within it: stop and tell the user; the
  import demo then goes through Swagger UI.
- Before the last U5 commit run everything: mvnw clean test, pytest, npm run check, screen check, npm run e2e.
- The user's own backend has been running on 8080 since 2026-10-20 15:37 (pid 10916): don't stop it and don't run
  mvnw clean in core/ while it runs (clean deletes its classes). Backend tests run in a separate copy:
  scratchpad testcopy (core/src + docs + ui/openapi.json; its own target/); a second backend for screen checks runs
  from that copy on 8081 (copy core/src/main/resources/static into it after npm run build:backend).
- U5a (45e2220): /requirements (+ search, filters), /requirements/{id} (version history with word diffs from the new
  RequirementDetail.Version.changesFromPrevious), the applicability panel (requirement detail + coverage cell), the
  queue's "Pending applicability proposals" tab. Checks: backend 575, pytest 159, UI 168, screen check clean.

## U5 approved (2026-10-20), order U5c -> U5a -> U5b; handoff updated after each commit
- Changes the user asked for: build U5c (AI runs) first, then U5a (requirements + applicability), then U5b (import);
  a ready-made synthetic demo document in docs/demo/ for the import (an amendment changing one section and adding one,
  with the exact batch rows), so the import demo takes two minutes; design choices 1-3 as recommended (manual section
  rows, "propose not applicable" on requirement detail and coverage cell, no document list endpoint).
- Estimate: U5c 0.5 day, U5a 1-1.5 days, U5b 1.5 days incl. the demo document = 3-3.5 days, above the ~2 days asked.
  Cut first from import: creating a NEW regulation (only a new version of an existing one, which the demo needs),
  the renumbering field (matchRequirementId), the coverage preview (keep the impact preview), the import history
  dialog. Then from U5a: the separate /applicability list page (keep propose / confirm / reject / withdraw / history
  on the requirement detail and the coverage cell). With those cuts: about 2-2.5 days.
- a3bc1ff (2026-10-20): not-allowed buttons (ReasonButton) explain themselves by keyboard and tap, not only hover
  (found by a real-browser check after the user's U4 manual test); open item: model registry not visible in the app.
- U4 manual check by the user: self-demotion as the only admin refused with "Last active admin" + the explanation;
  greyed own-row buttons showed the reason on hover.

## Done: U4 (772fc4f, db4a117)
- U4 step 4 done (2026-10-20): npm run e2e (ui/e2e/): throwaway postgres:18 + real backend on 18080; reviewer approves
  a pending AI suggestion and sees it in the history; Swagger UI under its CSP. Passed twice (about 35 s each), well
  within the half-day timebox, so no manual checklist was needed.

## Done: U4 steps 1-3 (2026-10-20)
- /admin: Users tab (filters, create, change role, deactivate / reactivate, reset password, unlock, history) and
  Service accounts tab (accounts with keys; create account, create key, revoke). Every action confirmed in a dialog;
  own row without deactivate / reset; problem types explained.
- Secrets (temporary passwords, new keys) shown once with copy + warning, fetched outside the query cache, dropped
  from state on close; responses carry Cache-Control: no-store (tested over HTTP).
- GET /api/admin/users/{id}/history (admins; AccessRules + SecurityMatrixTest): created, role changes, deactivation,
  password resets, own changes, wrong passwords, lockouts, unlocks.
- Change password: live rule checklist, forced-change explanation + Log out, "Password changed: log in again".
- Guides for the new page; screen check covers the admin screens (as the seed admin, dialogs cancelled).

## Done: guide redesign (ad0573a, 2026-10-19)
- Drawer behind a "How to read this page" button; short definitions on hover (300 ms), focus and tap; first-visit
  hint; the four rules stated once; shares with counts; synthetic runs labelled.

## U5 (after U4, stop to report)
- Requirements browse / search with version history.
- Applicability: propose, confirm / reject, withdraw, history.
- Regulation import: upload, batch with preview, confirm / reject / cancel.
- AI runs: per model version, with counts.

## After U5
- Full run-through of the whole system, bug fixes, demo script.

## Notes for the next session
- The capture script (ui/scripts/capture-fixtures.mjs) also refreshes the older fixtures, which change from day to
  day (dates, days until a change). Keep only the fixtures a step needs, or re-run the UI tests after a full refresh.
- Restarting the backend for the screen check: build first (npm run build:backend), stop the java process on 8080,
  start .\mvnw.cmd spring-boot:run; stop it again before mvnw clean test (clean deletes what it runs from).
