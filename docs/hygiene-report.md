# Hygiene report (2026-10-22)

Secret and dependency scans before the final demo. Only trivial, safe fixes were made (patch releases of the same
line, each at least two weeks old, like every dependency in this project); everything else is reported.

## Secrets: gitleaks 8.30.1 (official release, checksum verified)

| Scan | Result |
|---|---|
| Full Git history (60 commits), no allowlist | 3 findings, all synthetic: the documented demo API key (in `docs/demo/checklist.md`), and two made-up temporary passwords in UI tests (`ui/src/test/admin.ts`, `ui/src/auth/auth.test.tsx`) |
| Full Git history, with `.gitleaks.toml` | no leaks |
| Working tree (517 files: tracked, plus git-ignored local files such as `ai-service/.env`, `core/config/application-local.yml`, `notes/`; without installed dependencies and build output) | no leaks |

`.gitleaks.toml` (committed) keeps gitleaks' default rules and allows exactly three values, each matched as a whole
(anchored): the synthetic demo API key (documented in CLAUDE.md) and the two test-only placeholder passwords.
Checked both ways: with one character changed, each value is reported again.

**No real secret has ever been committed.** Re-run: `gitleaks git . --config .gitleaks.toml`.

## Vulnerable dependencies: OSV-Scanner 2.6.0 (official release, checksum verified)

Scanned `ui/package-lock.json` (381 packages) and `core/pom.xml` (with transitive dependencies from Maven Central).

| Package | Was | Advisories (highest CVSS) | Fixed by | Now |
|---|---|---|---|---|
| org.apache.tomcat.embed:tomcat-embed-core (embedded web server) | 11.0.24 | 3, authentication bypass / authorization (9.8) | 11.0.25 | **11.0.27** (6 Oct) |
| tools.jackson.core:jackson-core / -databind (JSON, Jackson 3) | 3.1.5 | 7, denial of service and parsing limits (7.5) | 3.1.7 | **3.1.7** (22 Sep) |
| com.fasterxml.jackson.core:jackson-core / -databind (Jackson 2) | 2.21.5 | 7 (7.5) | 2.21.7 | **2.21.7** (21 Sep) |
| vite (UI build tool and dev server; not shipped to the browser) | 8.3.2 | 6, dev-server file exposure and Windows editor launch (7.5) | 8.3.3 | **8.3.4** (8 Oct) |

The Java versions are overrides of Spring Boot 4.1.1's managed versions (`tomcat.version`, `jackson-bom.version`,
`jackson-2-bom.version` in `core/pom.xml`, with a comment): no Spring Boot patch release with them exists yet. Remove
each override once a Spring Boot release manages that version or a newer one.

After the updates: OSV-Scanner reports **0 vulnerable packages**; `npm audit`: 0 vulnerabilities. Verified with the
full checks: backend 575 tests (`mvnw clean test`), UI 184 tests, typecheck and lint, the screen check (no CSP
violations, no page errors), the four end-to-end tests.

## Python (AI service): pip-audit 2.10.1 (PyPI, in a separate tool environment)

Audited the 47 packages installed in `ai-service/.venv` (pinned list from `pip freeze`).

| Package | Version | Advisories | Fix | Decision |
|---|---|---|---|---|
| pillow | 12.3.0 | 24 (image decoding) | 13.0.0 (major) | **Not changed.** Pulled in only by fastembed, for image models; RegBridge embeds text only and never imports Pillow, so the affected code isn't reached. A major update could conflict with fastembed's requirements: revisit when fastembed supports Pillow 13. |
| certifi | 2026.7.22 | 1 (CA bundle) | 2026.10.19 | **Not changed yet**: the fix is 3 days old (the project takes versions at least two weeks old). Take it after 2 November 2026 (`pip install -U certifi` in the venv). The AI service only calls the local backend over http://localhost. |

## Available updates (report only, no change)

From `versions-maven-plugin` for the backend's direct dependencies:

- PostgreSQL JDBC driver 42.7.13 -> 42.7.14 (patch, 7 Oct; no advisory against 42.7.13): can be taken with the next
  Spring Boot patch.
- Flyway 12 -> 13: a major version; plan it with care (migration tooling).
- Spring Boot 4.1.1 -> 4.2.0-M2: a milestone, not a release.

## How to repeat

```text
gitleaks git . --config .gitleaks.toml
osv-scanner scan source -L ui/package-lock.json -L core/pom.xml
cd ui; npm audit
pip-audit -r <(ai-service/.venv pip freeze --exclude-editable) --no-deps --disable-pip
cd core; mvnw versions:display-dependency-updates -DprocessDependencyManagement=false
```
