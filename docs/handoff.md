# RegBridge handoff (read first, keep updated)

Every session reads this file first and updates it before ending (what was done, what is next).
Tracked in Git (project planning only; nothing private).

Last updated: 2026-10-20

## State
- Commits: ad0573a guide redesign; next commit = U4 steps 1-3 (administration, change-password polish, user history
  endpoint, handoff moved here). Not pushed (origin/main is at 8a20ae2).
- UI steps U1-U3 + guide redesign + U4 steps 1-3 done; backend Spring Security steps 1-4, V1-V9; AI service steps 2-4.

## Now: U4 step 4 - end-to-end smoke test (timeboxed to half a day)
- Playwright against the real app: log in -> approve a pending suggestion -> see it in the mapping's history; Swagger
  UI under the CSP.
- If it isn't working within the timebox: a written manual demo checklist instead (docs/).
- Then stop and report U4.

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
