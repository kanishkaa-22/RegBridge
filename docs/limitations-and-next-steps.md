# RegBridge: limitations and next steps

RegBridge is a working prototype: the backend, the review UI and the AI service run end to end on synthetic data,
with automated tests at every layer (about 575 backend, 160 AI service and 185 UI tests, plus end-to-end tests that
run the demo). This page lists honestly what it does **not** do yet, why that matters, and the next step for each.
It is built from the "Open items" the project has kept since the start (CLAUDE.md).

Sizes are rough: **S** = hours, **M** = days, **L** = a week or more.

## 1. Before any real deployment

These don't matter on one laptop with synthetic data; each one matters as soon as other people or real data are
involved.

| Limitation | Why it matters | Next step | Size |
|---|---|---|---|
| The app runs the database migrations itself, so it holds the schema owner's password. | A compromised app could change the schema. The app's own database role can't (no DDL, no DELETE), but the owner's can. | Run migrations as a separate deployment step (Flyway CLI or a migration job) and give the app only the runtime role's password. | S |
| Served over plain HTTP on localhost. | The session cookie is marked Secure; browsers make an exception only for localhost. Elsewhere logins would fail, or worse, travel unencrypted. | Serve over HTTPS only, behind a reverse proxy with HSTS. | S |
| The JVM's time zone is whatever the machine says. | On Windows it can be the old name Asia/Calcutta, which PostgreSQL on Linux refuses at connect (found while testing; tests and the demo scripts already run in UTC). | Pick UTC or Asia/Kolkata explicitly for the app and test against a Linux PostgreSQL. | S |
| Sessions and the login rate limit live in the app's memory. | A restart logs everyone out; two app instances wouldn't share sessions or the limit. | Spring Session JDBC (sessions in PostgreSQL) and a shared rate limit; behind a proxy, trust exactly that proxy's forwarded address. | M |
| Swagger UI and the API description are open to every logged-in person. | Useful while building; in production it hands every user a full map of the API. | Turn them off in production, or allow them to admins only. | S |
| Service accounts use a hashed, rotatable API key. | Adequate (hashed, expiring, at most two per account, revocable), but a long-lived secret. | OAuth2 client credentials: short-lived tokens with a narrow scope; needs an authorization server. | M |
| No password reset by email. | An admin resets a password and passes the temporary one on by hand. | A mail service, signed single-use tokens, rate limits. | M |
| The UI is built and copied by an npm script. | Building a release takes two commands in the right order. | A Maven profile that builds the UI into the jar (one command). | S |

## 2. Real regulation data

| Limitation | Why it matters | Next step | Size |
|---|---|---|---|
| Only synthetic data has been loaded; the real-data database is empty. | Everything shown is evidence about the method, not about real IRDAI text. | Load real IRDAI regulations and circulars after item 2. | M |
| IRDAI's terms of use and the copyright position are not yet confirmed. | RegBridge stores copies of documents and quotes requirement text verbatim. | Get the position confirmed; until then only regulations, circulars and guidelines (no orders naming individuals). | S (to ask) |
| Requirement text is typed or pasted into an import by a reviewer. | Slow, and the confirming reviewer must check it against the document by eye. | Extract the text from the PDF/HTML automatically and check that every section's text really is in the document (the AI service would propose import items). | L |
| A new wording takes effect when its import is confirmed. | Amendments often take effect on a later date; per-section effective dates are not modelled. | Effective dates per section in the import and in the requirement history. | M |
| Section numbers sort as text ("Regulation 10" before "Regulation 2") in the API. | Lists look disordered on real regulations with many sections (the UI's matrix already sorts naturally). | A parsed sort key (e.g. a generated column) for natural order. | S |
| Coverage and change impacts are computed on every request. | Fine for thousands of cells; real IRDAI data times many products may be slow. | A precomputed (materialized) table refreshed on change. | M |

## 3. Review workflow

| Limitation | Why it matters | Next step | Size |
|---|---|---|---|
| A rejected requirement-artifact pair can't be proposed again. | Decisions are final by design; if the artifact is later fixed, there is no clean way back. | A deliberate "reopen" with its own audit trail (new migration). | M |
| Applicability is recorded only when a reviewer confirms "not applicable". | Every other pair is assumed to apply, so "uncovered" can include pairs nobody has assessed yet. | An explicit "assessed: applies" decision, and coverage that separates unassessed from uncovered. | M |
| No way to create a manual mapping in the UI. | Reviewers can only decide AI suggestions and carry forward; the API supports manual mappings. | A "propose a mapping" form (requirement + artifact pickers). | S |

## 4. The AI

| Limitation | Why it matters | Next step | Size |
|---|---|---|---|
| Accuracy is shown per model version only as approved-of-decided. | That share depends on which suggestions reviewers chose to decide. The real evaluation (on the random audit sample) and confidence calibration run in the AI service (`regbridge-ai evaluate`) but aren't shown in the app. | Report the AI service's evaluation to the backend and show it per model version. | M |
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

- The UI bundle is a single file of about 520 kB (Vite warns above 500 kB): split it by page once there are more
  pages (**S**).
- Dependency and secret scans were part of the final checks (docs/hygiene-report.md); keep running them before each
  release.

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
