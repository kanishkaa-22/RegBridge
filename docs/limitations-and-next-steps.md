# RegBridge: limitations and next steps

RegBridge is a working prototype: the backend, the review UI and the AI service run end to end on synthetic data,
and one real IRDAI regulation has been imported into the separate real environment (section 2 below), with automated
tests at every layer (about 670 backend, 200 AI service and 200 UI tests, plus end-to-end tests that run the demo). This page lists honestly what it does **not** do yet, why that matters, and the next step for each.
It is built from the "Open items" the project has kept since the start (CLAUDE.md).

Sizes are rough: **S** = hours, **M** = days, **L** = a week or more.

## 1. Before any real deployment

These don't matter on one laptop with synthetic data; each one matters as soon as other people or real data are
involved.

| Limitation | Why it matters | Next step | Size |
|---|---|---|---|
| In development and the demo the app runs the database migrations itself, so it holds the schema owner's password. (The real instance doesn't: migrations are a separate step there, and it refuses to start on a database that is behind.) | A compromised app could change the schema. The app's own database role can't (no DDL, no DELETE), but the owner's can. | Do everywhere what the real instance does: migrations as a separate deployment step, the app with only the runtime role's password. | S |
| Served over plain HTTP on localhost. | The session cookie is marked Secure; browsers make an exception only for localhost. Elsewhere logins would fail, or worse, travel unencrypted. | Serve over HTTPS only, behind a reverse proxy with HSTS. | S |
| Sessions and the login rate limit live in the app's memory. | A restart logs everyone out; two app instances wouldn't share sessions or the limit. | Spring Session JDBC (sessions in PostgreSQL) and a shared rate limit; behind a proxy, trust exactly that proxy's forwarded address. | M |
| Swagger UI and the API description are open to every logged-in person. | Useful while building; in production it hands every user a full map of the API. | Turn them off in production, or allow them to admins only. | S |
| Service accounts use a hashed, rotatable API key. | Adequate (hashed, expiring, at most two per account, revocable), but a long-lived secret. | OAuth2 client credentials: short-lived tokens with a narrow scope; needs an authorization server. | M |
| No password reset by email. | An admin resets a password and passes the temporary one on by hand. | A mail service, signed single-use tokens, rate limits. | M |
| The UI is built and copied by an npm script. | Building a release takes two commands in the right order. | A Maven profile that builds the UI into the jar (one command). | S |

## 2. Real regulation data

| Limitation | Why it matters | Next step | Size |
|---|---|---|---|
| One real regulation is loaded: the IRDAI Master Circular on Protection of Policyholders' Interests (2024), Section 2, 94 requirements, proposed by the AI service from the PDF and confirmed by one reviewer (1 Nov 2026). No real product yet. | Coverage, mappings and change impact on real data need a real product; until then the real environment shows requirements only. | The product import (next section). | - |
| IRDAI's terms of use and the copyright position are not yet confirmed. | RegBridge stores copies of documents and quotes requirement text verbatim. | Get the position confirmed; until then only regulations, circulars and guidelines (no orders naming individuals). | S (to ask) |
| The section splitter is tuned on one document (the master circular's Section 2). | Other circulars lay out headings, lists and tables differently; Section 1 of the same circular (tables) is left out on purpose. | Run the dry run (coverage, random sample, cross-check) on each new document type and tune before importing. | S per type |
| One unexplained one-off: a dry run on 1 Nov 2026 printed words run together ("fairlyat", "shallalso", ...) that are not in the stored pages and could not be reproduced (not with PDFBox, the real instance's jar or the API path, on the same file). | Words run together would pass the verbatim check if the stored text itself had them. | Covered: the dry run's `--pdf` cross-check compares every proposed word with a second, independent extraction (pdftotext) and warns on any difference; the import guide makes it a stop condition. | - |
| A new wording takes effect when its import is confirmed. | Amendments often take effect on a later date; per-section effective dates are not modelled. | Effective dates per section in the import and in the requirement history. | M |
| Section numbers sort as text ("Regulation 10" before "Regulation 2") in the API. | Lists look disordered on real regulations with many sections (the UI's matrix already sorts naturally). | A parsed sort key (e.g. a generated column) for natural order. | S |
| Coverage and change impacts are computed on every request. | Fine for thousands of cells; real IRDAI data times many products may be slow. | A precomputed (materialized) table refreshed on change. | M |

## Next step: product import (ICICI Lombard Elevate)

Dropped for the 3 Nov 2026 deadline; it is the next step, chosen and checked:

- **Product:** ICICI Lombard Elevate (retail health, indemnity), UIN ICIHLIP27057V062627, product code ICICI-ELEVATE.
- **Documents checked:** the policy wording (111 pages), the Customer Information Sheet (16) and the prospectus (70):
  all born-digital, not encrypted, text extraction permitted; links and SHA-256 in docs/real-data/sources.md (the files
  stay outside Git). The wording's structure was analysed: numbered benefits (1-34, with 34.1.x), exclusions under
  IRDAI's standard codes (Excl01...), roman-numbered conditions, definitions, and annexures (ombudsman list,
  non-payable items).
- **Scope agreed:** the policy wording only (the CIS and prospectus repeat it); the AI service as maker of a product
  import batch, so a single operator can confirm it; reuse the regulation import's machinery (batch, verbatim check,
  context, sign-off, history); one artifact per benefit, exclusion (by IRDAI code) and condition, codes from the
  document's own numbering (e.g. PW-B34.1.1, PW-EXCL01); definitions as one artifact; annexures left out; no new
  screens (started through the API, reviewed on the existing import pages); effective date as printed on the wording,
  marked approximate.
- **What it unlocks:** the full chain on real data: the AI proposes the wording's sections, a reviewer confirms, the
  AI suggests mappings to the circular's requirements, a reviewer approves, and coverage shows what is covered and
  what is a gap. It is also the first real test of the AI's matching (everything so far is synthetic evidence).
- **Size:** M (about two days: a product import batch in the backend, a splitter profile for policy wordings, tests,
  a step-by-step guide).

## 3. Review workflow

| Limitation | Why it matters | Next step | Size |
|---|---|---|---|
| A rejected requirement-artifact pair can't be proposed again. | Decisions are final by design; if the artifact is later fixed, there is no clean way back. | A deliberate "reopen" with its own audit trail (new migration). | M |
| Applicability is recorded only when a reviewer confirms "not applicable". | Every other pair is assumed to apply, so "uncovered" can include pairs nobody has assessed yet. | An explicit "assessed: applies" decision, and coverage that separates unassessed from uncovered. | M |
| No way to create a manual mapping in the UI. | Reviewers can only decide AI suggestions and carry forward; the API supports manual mappings. | A "propose a mapping" form (requirement + artifact pickers). | S |

## 4. The AI

| Limitation | Why it matters | Next step | Size |
|---|---|---|---|
| The app shows a first look at accuracy: audit precision per model version and the miss rate, each only from 10 decisions. | They are counts, not evaluation evidence: the miss rate counts a manual mapping as a miss even if the AI never had a chance to suggest that pair, and with today's handful of decisions they read "not enough decisions yet". The real evaluation (held-out families, calibration, bootstrap) runs in the AI service (`regbridge-ai evaluate`) and isn't shown in the app. | Report the AI service's evaluation to the backend and show it per model version; record whether a manual pair existed when the AI last ran. | M |
| The model registry (which model is in use, which were rejected, and why) isn't visible in the app. | It lives in the AI service's model folder; the app sees only the model name and version each run reports. | The AI service reports its registry with each run, or through a small endpoint. | S-M |
| The evidence that learning helps comes from a simulation on synthetic data. | It shows how the method behaves (including a failure that was found and fixed), not accuracy on real IRDAI text. | Repeat the evaluation on real decisions once real data is reviewed. | L (needs data) |

## 5. Cut from the UI to meet the deadline (the API has them)

These work through the API (Swagger UI) but have no screen yet.

- Regulation import: creating a **new** regulation (the UI imports a new version of an existing one), renumbered
  sections, the import's coverage preview, and its history.
- Applicability: a full list with filters (status, kind, active, requirement, product); the UI has the pending
  proposals in the review queue and the actions on the requirement page and the coverage cell.

Each is **S-M** in the UI; the backend, the rules and their tests are done.

## 6. Housekeeping

- The UI bundle is a single file of about 880 kB (Vite warns above 500 kB): split it by page once there are more
  pages (**S**).
- Dependency and secret scans were part of the final checks (docs/hygiene-report.md); keep running them before each
  release.

## 7. Real data: how it gets in

Steps 2 to 4 are built and were used for the first real import (the master circular: proposed 1 Nov 2026, confirmed
5 Nov 2026); steps 1 and 5 are not built yet.

1. **Watch IRDAI's circulars list daily.** No official feed or API was found, so a small watcher would read IRDAI's
   published list of circulars and regulations once a day and note new entries (title, date, link). Polite: once a
   day, identified, respecting the site's terms.
2. **Download each new PDF and fingerprint it.** The file is stored as uploaded with its SHA-256 (already how
   RegBridge stores documents); the same file again is recognised, never imported twice.
3. **AI splits the document into sections.** The AI service proposes the import's rows (section number and verbatim
   text) from the PDF's text, marked as AI-suggested (the import model already has an origin for this).
4. **A reviewer confirms the import.** As today: nothing changes until a second reviewer has checked each section
   against the document and confirmed; changed wording becomes change impacts.
5. **Product artifacts from the insurer's systems.** Forms, rules, rates and guidelines would come from where they
   live, e.g. a Guidewire product-model export (PolicyCenter product definitions, forms and rating), mapped onto
   RegBridge's artifacts with their versions and effective dates, instead of the synthetic generator.

**Blockers**

| Blocker | Why | What it takes |
|---|---|---|
| IRDAI's terms of use and copyright | RegBridge stores copies of documents and quotes verbatim text. | Get the position confirmed before importing; until then regulations, circulars and guidelines only. |
| PDF text extraction | Born-digital PDFs work (text per page, a word-for-word check, a second extraction as cross-check); scanned PDFs are read only through an existing OCR layer, and tables break the splitter. | An OCR step for scans without a text layer; a table-aware splitter. |
| Bilingual documents | The splitter drops mostly-Devanagari lines and the reviewer picks the English pages (done for the master circular). | Detect the English pages automatically. |
| Verbatim result fixed at submission (by design) | The word-for-word check runs once, when the import is created, and its result is stored with the item and never re-run (the item is fixed after insert). A later fix to the check therefore doesn't change a pending import: a reviewer compares the section with the page and signs it off with a reason instead. The master circular's Para 14.1 is the example: proposed before the fix for "e--" / "proposal" (a word processor's line-break hyphen after "e-"), stored not found, signed off on 5 Nov 2026; today's check finds it on page 143. Why: the stored result is what the maker and the checker both saw, so the record never changes under a decision. | Nothing, unless re-checking is wanted: then a new, explicit step (re-run the check on a pending batch as a new recorded result, never overwriting the old one), or reject and propose the import again. |
| Real users | The real environment has one reviewer (single operator): AI-proposed imports can be confirmed, but manual mappings and applicability decisions need a second person (maker-checker stays on). | A second reviewer from compliance, with their own account (the admin pages are ready). |

## 8. Measuring time saved

RegBridge now records how long a reviewer looks at a suggestion before deciding it: the visible time on the mapping's
detail page (paused while the tab is hidden), shown as a median with its count on the dashboard and per model
version on the AI runs page, from 10 timed decisions. It is **reported by the browser**, so it is indicative, not
tamper-proof; decisions made straight from the queue list aren't timed, and times over an hour are left out.

To estimate the time saved, compare it with how long the same work takes without the AI:

| | Value | How it was measured |
|---|---|---|
| **Baseline without AI** (minutes per requirement x product: finding the right document and checking it by hand) | _to be filled in: ___ minutes_ | _by hand: a stopwatch over a few requirements, searching the product documents without RegBridge_ |
| **With RegBridge** (median review time per decision) | _from the dashboard after the run-through: ___ (n = ___ timed decisions)_ | the app (browser-measured visible time on the detail page) |

Read the comparison as **indicative only**: one person, synthetic data, a handful of decisions, and the two numbers
don't measure exactly the same task (the baseline includes finding the candidate document, which the AI does). A
real measurement needs several reviewers, real documents and enough decisions on both sides.

## What is solid

So the list above is read in proportion:

- **Rules enforced in depth:** maker-checker, final decisions and the service account's limits are each enforced by
  the UI, the service layer and a database constraint or trigger; tests prove each layer refuses on its own.
- **Audit:** every insert, update and delete is written to an append-only audit log by database triggers; the app's
  database role can't delete or truncate anything.
- **Verbatim text:** requirement text is never edited; a change is a new version with a word-level diff.
- **Security basics:** sessions with HttpOnly / Secure / SameSite cookies, CSRF protection, BCrypt passwords,
  lockout and a rate limit, a role matrix tested endpoint by endpoint, a strict Content-Security-Policy checked on
  every screen.
- **AI kept honest:** the AI only suggests; promotion of a new model is judged on a random audit sample, after a
  simulation showed that judging on other decisions promoted a worse model.
- **Tests that keep the documentation true:** the demo script and the import demo run as end-to-end tests; the UI's
  test data is captured from the real API and checked against its specification.
