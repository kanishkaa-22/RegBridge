# RegBridge

RegBridge links Indian general-insurance regulation (IRDAI) to an insurer's product documents (forms, rules, rates,
guidelines). An AI service suggests which document meets which requirement; human reviewers decide, never on their own
work (maker-checker); the coverage report shows the gaps; when a regulation changes, RegBridge shows which earlier
decisions need another look. Every change is written to an audit log by the database itself.

This repository runs on **synthetic data**: a fictitious regulator (SYN-IRA) and three fictitious products.

- `core/`: the backend (Java 25, Spring Boot 4.1, PostgreSQL 18, Flyway)
- `ui/`: the reviewer UI (React, TypeScript, Vite, Mantine), served by the backend
- `ai-service/`: the AI service (Python 3.14, local and free: fastembed, scikit-learn)
- `docs/`: database roles, synthetic data, the demo (`docs/demo/`), [limitations and next steps](docs/limitations-and-next-steps.md),
  the [hygiene report](docs/hygiene-report.md)
- `CLAUDE.md`: the project's full rules and design notes; `docs/handoff.md`: the current state of work

The commands below are for **Windows with PowerShell**, where the project is built and tested.

## 1. Prerequisites

| Tool | Version | Used for |
|---|---|---|
| JDK | 25 (e.g. Eclipse Temurin), `JAVA_HOME` set | the backend (the Maven wrapper downloads Maven itself) |
| PostgreSQL | 18, server running, `psql` on `PATH` (e.g. `C:\Program Files\PostgreSQL\18\bin`) | the databases |
| Node.js | 24 | building and testing the UI |
| Python | 3.14, with the `py` launcher | the AI service |
| Docker Desktop | running | the backend's tests and the end-to-end tests (throwaway PostgreSQL containers) |
| Microsoft Edge | installed | the screen check and the end-to-end tests (Playwright drives it) |
| Git | any recent | |

You also need the password of a PostgreSQL superuser (usually `postgres`).

## 2. Get the code

```powershell
git clone https://github.com/kanishkaa-22/RegBridge.git
cd RegBridge
```

## 3. Install the parts

```powershell
# UI (exact versions from package-lock.json), then build it into the backend
cd ui
npm ci
npm run build:backend         # builds and copies the UI into core/src/main/resources/static/
cd ..

# AI service: its own virtual environment ("python" alone may be another installation)
cd ai-service
py -3.14 -m venv .venv
.\.venv\Scripts\python.exe -m pip install --upgrade pip
.\.venv\Scripts\python.exe -m pip install -e ".[dev]"
.\.venv\Scripts\regbridge-ai.exe download-model   # once, about 65 MB into ai-service/.cache
cd ..
```

The backend needs no install step: `core\mvnw.cmd` downloads Maven and the dependencies on first use.

## 4. The demo database (regbridge_dev)

One script creates everything from scratch: the database roles (if missing), the database `regbridge_dev` marked as
synthetic, the schema (Flyway migrations), the runtime role's rights, the synthetic data, and one AI run. It is safe
to run again and again (each run starts from an empty database), and it refuses to touch the real-data database.

```powershell
powershell -ExecutionPolicy Bypass -File docs\demo\reset-demo.ps1
```

It asks for three passwords (or takes them from the environment variables shown):

| Asked for | Environment variable | What it is |
|---|---|---|
| the PostgreSQL superuser's password | `PGPASSWORD_SUPERUSER` | to create the database and the roles |
| `regbridge_owner`'s password | `FLYWAY_PASSWORD` | the schema owner; runs the migrations. Choose one now if the role doesn't exist yet |
| `regbridge_app`'s password | `DB_PASSWORD` | the app's runtime role (read, insert, update; no delete, no DDL). Choose one now if new |

If the roles already exist, their passwords are left unchanged and you must give their current ones. The script
ends with the demo logins (all synthetic people use the password `RegBridge-Demo-2026`).

## 5. Run the backend (with the UI)

The backend reads its database settings from environment variables; set the two passwords for this PowerShell
session (they never go into a file):

```powershell
function Read-Secret($prompt) {
  $s = Read-Host -AsSecureString $prompt
  [Runtime.InteropServices.Marshal]::PtrToStringBSTR([Runtime.InteropServices.Marshal]::SecureStringToBSTR($s))
}
$env:DB_PASSWORD = Read-Secret "regbridge_app password"
$env:FLYWAY_PASSWORD = Read-Secret "regbridge_owner password"
cd core
.\mvnw.cmd spring-boot:run
```

Open <http://localhost:8080> and log in, e.g. as `reviewer.a@regbridge.local` / `RegBridge-Demo-2026`.

| Variable | Default | Meaning |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/regbridge_dev` | the database (never defaults to the real one) |
| `DB_USER` / `DB_PASSWORD` | `regbridge_app` / none | the runtime role |
| `FLYWAY_USER` / `FLYWAY_PASSWORD` | `regbridge_owner` / none | the schema owner (migrations) |
| `SERVER_PORT` | `8080` | the HTTP port |

On a Linux PostgreSQL server, start the JVM in UTC (`.\mvnw.cmd spring-boot:run "-Dspring-boot.run.jvmArguments=-Duser.timezone=UTC"`):
the old Windows zone name Asia/Calcutta is refused there.

While working on the UI: keep the backend running and use `cd ui; npm run dev`, then <http://localhost:5173> (Vite
forwards `/api` to the backend).

## 6. Run the AI service

```powershell
cd ai-service
Copy-Item .env.example .env       # .env is git-ignored
# in .env: REGBRIDGE_AI_API_KEY=<the key>. On the synthetic demo database the documented demo key works:
#          rbk_demoaisvc001_SYNTHETIC-demo-key-not-secret-0123456789abc
.\.venv\Scripts\regbridge-ai.exe suggest --dry-run   # what it would suggest
.\.venv\Scripts\regbridge-ai.exe suggest             # submit; the suggestions appear in the review queue
.\.venv\Scripts\regbridge-ai.exe train               # learn from reviewers' decisions (see ai-service/README.md)
```

For real data an admin creates a service account and a key in the UI (Administration, Service accounts); the key is
shown once.

## 7. The demo

- [docs/demo/demo-script.md](docs/demo/demo-script.md): a 15-minute demo in story order, with what to click and say,
  and how to record a backup video.
- [docs/demo/checklist.md](docs/demo/checklist.md): a role-by-role manual run-through of every page.
- [docs/demo/README.md](docs/demo/README.md): the fictitious regulation amendment used for the import.

Reset before each demo (step 4).

## 8. Tests

| What | Command | Needs |
|---|---|---|
| Backend (575 tests) | `cd core; .\mvnw.cmd clean test` | Docker Desktop (no database password: a throwaway PostgreSQL container) |
| AI service | `cd ai-service; .\.venv\Scripts\python.exe -m pytest` | nothing (no network) |
| UI: typecheck, lint, tests | `cd ui; npm run check` | |
| End to end (the demo script, the import, Swagger) | `cd ui; npm run build:backend; npm run e2e` | Docker Desktop, Edge, port 18080 free |
| Every screen under the CSP | `cd ui; node scripts/csp-check.mjs` | the backend running on 8080 with the built UI and the demo data |

## 9. The real-data database (later)

Real IRDAI data goes into a separate database, `regbridge`, never mixed with the synthetic one. Before importing any
real document, read the copyright note in [docs/limitations-and-next-steps.md](docs/limitations-and-next-steps.md).

```powershell
psql -U postgres -c "CREATE DATABASE regbridge OWNER regbridge_owner"
psql -U postgres -c "ALTER DATABASE regbridge SET regbridge.data_kind = 'real'"
psql -U postgres -d regbridge -v owner=regbridge_owner -f docs/db/runtime-role.sql
# start the backend once with DB_URL=jdbc:postgresql://localhost:5432/regbridge (it migrates), then again:
psql -U postgres -d regbridge -v owner=regbridge_owner -f docs/db/runtime-role.sql
```

The first admin: `cd core; .\mvnw.cmd -q compile exec:java "-Dexec.mainClass=com.regbridge.core.security.HashPassword"`
prints a BCrypt hash; insert the admin at the `psql` prompt (not on the command line: the hash contains `$`), as
described in CLAUDE.md ("First real admin"). The demo credentials are refused on a database marked `real`.

## How this README was verified

On 2026-10-22, by following it in a fresh clone from GitHub (in a separate folder on the development machine, in about
25 minutes):

- Sections 2 and 3 as written: `npm ci`, the UI build into the backend, the AI service's new virtual environment, its
  install and the model download.
- Section 4: the reset script from the clone, against a throwaway PostgreSQL 18 server with no RegBridge roles yet
  (it created them, migrated, loaded the seed, made one AI run with 5 suggestions, 1 in the audit sample).
- Section 5: the clone's backend with the environment variables shown (on port 8082, as 8080 was in use): a wrong
  password stops the start with "password authentication failed"; with the right ones, Reviewer A logs in and the UI
  is served.
- Section 8: backend 575 tests, AI service 159, UI check (184 tests, typecheck, lint), end to end 4 of 4. Found on
  the way: two slow UI tests exceeded Vitest's default 5 seconds on a fresh clone's first run; the UI tests now allow
  20 seconds each (`ui/vite.config.ts`) and wait up to 10 seconds for a page element (`ui/src/test/setup.ts`).

**Not verified:** installing the prerequisites (section 1) on a fresh machine (they were already installed); the
screen check (section 8, needs the demo data on port 8080; it runs before every UI commit); section 6 beyond the
reset script's AI run; the real-data steps (section 9), which follow CLAUDE.md and were not re-run.
