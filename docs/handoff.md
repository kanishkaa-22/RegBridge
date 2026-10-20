# RegBridge handoff (read first, keep updated)

Every session reads this file first and updates it before ending (what was done, what is next).
Tracked in Git (project planning only; nothing private).

Last updated: 2026-10-20

## State
- Commits: ad0573a guide redesign; 772fc4f U4 steps 1-3 (administration, change-password polish, user history
  endpoint, handoff moved here); then the U4 E2E commit. Not pushed (origin/main is at 8a20ae2).
- UI steps U1-U4 + guide redesign done; backend Spring Security steps 1-4, V1-V9; AI service steps 2-4.

## Now: U5 plan proposed (2026-10-20), waiting for approval
- U5a requirements + applicability, U5b regulation import, U5c AI runs; one commit each (plan in the conversation;
  backend already complete for all four, no new endpoint planned).
- Open from U4: the user's manual check of "change role on my own row as the only admin" came back with the
  placeholder unfilled; expected 409 last-active-admin with the explanation in the dialog.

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
