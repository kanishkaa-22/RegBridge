# Manual run-through, role by role

A hand check of every page and every rule a person can meet, on the synthetic demo data (sections 0-6), then a
read-only look at the real environment (section 7). Tick each box when the
**expected** result is what you see; note anything else (page, step, what happened) and report it.

About 1.5-2 hours. Do the sections **in order**: each builds on the data the previous one created. All logins use the
demo password `RegBridge-Demo-2026`. One browser keeps one session for all its tabs, so for two people at once use
two browser profiles (or a normal and a private window).

## 0. Start clean

- [ ] Stop the synthetic instance (and any development backend), run
  `powershell -ExecutionPolicy Bypass -File docs\demo\reset-demo.ps1`.
  **Expected:** it ends with the demo logins and "audit sample: 1 pending suggestion(s) to decide first".
- [ ] Start the synthetic environment from the RegBridge folder (it builds the UI and the jar from the current code,
  then asks for the `regbridge_app` and `regbridge_owner` passwords):
  `powershell -ExecutionPolicy Bypass -File docs\real-data\run-instance.ps1 -Environment synthetic`;
  open <http://synthetic.localhost:8080>. **Expected:** the login page with the orange **SYNTHETIC** badge.

## 1. Viewer (`viewer@regbridge.local`): reads everything, decides nothing

- [ ] Log in. **Expected:** "Welcome, Synthetic Viewer", "Logged in as viewer. You can read everything, including the
  audit histories."; the orange **SYNTHETIC** badge in the header; a one-line hint "Hover any underlined term...".
- [ ] Dismiss the hint (x), reload. **Expected:** it stays dismissed.
- [ ] Menu: Dashboard, Review queue, Requirements, Coverage, Change impacts, Imports, AI runs, AI evidence.
  **Expected:** no **Administration**.
- [ ] **Dashboard.** **Expected:** four cards (Review, Coverage, Change impacts, AI suggestions); the coverage badges
  add up to "of N requirement x product cells"; "Approved of decided" shows a share with counts, e.g. "90% (9 of 10)";
  each model version labelled **synthetic**; "Median review time: Not enough timed decisions yet (n = 0)".
- [ ] Click **How to read this page**. **Expected:** a drawer from the right with the page's guide; it closes with
  Escape and never opens by itself.
- [ ] Hover a column header's (i), then click **More...** in its popup. **Expected:** the drawer opens at that entry,
  highlighted.
- [ ] **Review queue.** **Expected:** opens on **Audit sample** (1 item); tabs show counts; instead of Approve /
  Reject each row says "Pending".
- [ ] Tabs **All pending**, **Approved**, **Rejected**, **Pending applicability proposals**. **Expected:** each loads;
  sort options on the mapping tabs; the applicability tab says nothing waits.
- [ ] Open any mapping (click its section). **Expected:** requirement and artifact side by side, the AI's rationale
  and flags, the history; no Approve / Reject buttons.
- [ ] Open **Regulation 11(3) / CGL-G02 v1** (All pending). **Expected:** "Conflicting figures": 15 days and fourteen
  marked in yellow in both texts.
- [ ] **Requirements.** Search `grievance`. **Expected:** only requirements that mention grievances (e.g. Regulation
  11(1) and 11(3)), best matches first. Clear the search and tick **Include superseded wording**. **Expected:** an older Regulation 11(3) marked **superseded**.
- [ ] Open Regulation 11(3) (current). **Expected:** version history: the first wording in full, then the second as a
  word diff (fifteen struck through, fourteen added); Applicability per product, all **applies (assumed)**, no
  buttons; the mappings to this wording, each linked to its detail.
- [ ] **Coverage.** **Expected:** a matrix with green, yellow, red and grey hatched cells. Click a hatched cell.
  **Expected:** "Not applicable (confirmed)" with the reason, who decided, and the decision records with **History**.
- [ ] Change **As of** to a date after 2027-01-01. **Expected:** the matrix recomputes (artifact versions in force on
  that date).
- [ ] **Change impacts.** **Expected:** open items by urgency (Overdue first), word diffs for changed wording; **no**
  Carry forward buttons. Switch to **Resolved** and **All**, and filter by urgency. **Expected:** each loads.
- [ ] **Imports.** **Expected:** "No imports yet."; no **New import** button. Open `/imports/new` by address.
  **Expected:** "Only reviewers start imports."
- [ ] **AI runs.** **Expected:** two model versions (synthetic-mapper 0.1 from the seed and regbridge-ranker
  0+cold.bge-small.f1 from the reset), both synthetic. Click the newest run. **Expected:** counts, "Nothing skipped",
  an idempotency key, five suggestions with their status.
- [ ] On **AI runs**, the first-look figures. **Expected:** **Audit precision** "Not enough decisions yet (n = 0)" for
  both versions; **Median review time** "Not enough timed decisions yet (n = 0)" for both; **Miss rate** "Not enough
  decisions yet (n = 6)"; the note that these are a first look, shown from 10 decisions. Hover each header's (i):
  what it measures and its limit.
- [ ] **AI evidence.** **Expected:** the simulation report, marked synthetic; open an **Every round** section.
- [ ] Open `/admin` by address. **Expected:** "Only admins manage users, service accounts and API keys."
- [ ] Footer link **Swagger UI**. **Expected:** the API docs; open `GET /api/auth/me`, **Try it out**, **Execute**:
  200 with the viewer.
- [ ] Log out (user menu). **Expected:** the login page.

## 2. Reviewer A (`reviewer.a@regbridge.local`): proposes

- [ ] Log in. **Expected:** "You can review AI suggestions and decide mappings."
- [ ] **Review queue**, **Audit sample**: **Approve** the audit item (comment optional). **Expected:** a note
  "Approved"; the audit tab is empty; the item is under **Approved** with your name.
- [ ] **AI runs.** **Expected:** regbridge-ranker's audit precision "Not enough decisions yet (n = 1)"; its median
  review time still "(n = 0)": a decision from the queue list isn't timed.
- [ ] **Requirements**, open **Regulation 17(1)**. In Applicability, on **SYN-CGL**: **Propose not applicable**; try
  without a reason. **Expected:** the button stays disabled. Reason `Test: no short-period refunds in this product.`,
  **Propose**. **Expected:** "proposal pending"; **Confirm** and **Reject** are greyed out; hover or Tab to them:
  "You proposed it: another reviewer must confirm or reject it (maker-checker)."
- [ ] **Imports**, **New import**: follow docs/demo/README.md steps 2-5 (upload the amendment, regulation
  SYN-IRA/REG/2025/03, the two rows, **Create import**). **Expected:** the preview: 1 changed (thirty struck,
  twenty-one added), 1 new, the six other sections "stay current"; **Confirm** greyed out with the reason;
  **Cancel import** available.
- [ ] Upload the same file again on **New import**. **Expected:** "Document already exists ... Use the stored
  document instead"; the button **Use the stored document**. Leave the page.
- [ ] User menu, **Change password**: new password `short`. **Expected:** the rules list shows what is missing (12 to 64
  characters ...); the button stays disabled. **Cancel**.
- [ ] Log out.

## 3. Reviewer B (`reviewer.b@regbridge.local`): decides

- [ ] Log in. **Review queue**, **Pending applicability proposals**. **Expected:** Reviewer A's proposal for 17(1) x
  SYN-CGL, with Confirm and Reject available. Click **Reject** and leave the reason empty. **Expected:** the dialog's
  Reject button stays disabled; **Cancel**. Click the proposal's section link. **Expected:** the requirement page,
  the proposal's record highlighted.
- [ ] **Confirm** it (comment optional). **Expected:** SYN-CGL shows **not applicable**; **Coverage**: 17(1) x
  SYN-CGL is grey hatched.
- [ ] On the same pair: **Withdraw**, reason `Test: withdraw again.` **Expected:** "withdrawal pending"; the decision
  still counts (the cell stays hatched) until another reviewer confirms; **Confirm withdrawal** is greyed out for you.
- [ ] **All pending**: **Reject** Regulation 11(3) / CGL-G02 v1, reason `Promises 15 days; 14 required.` **Expected:**
  it moves to **Rejected**.
- [ ] Open Regulation 14(5) / CVP-G01 v1, **Approve** (comment `Settles within 30 days.`). **Expected:** "approved by
  Synthetic Reviewer B"; the history adds the approval with your comment; **Coverage**: 14(5) x SYN-CVP green.
- [ ] **Dashboard.** **Expected:** "Median review time: Not enough timed decisions yet (n = 1)": the approval on the
  detail page was timed (the rejection from the queue list wasn't).
- [ ] **Imports**, the pending import. **Expected:** "1 approved mapping(s) ... to reassess" on 14(5). **Cancel
  import** is greyed out (only its creator may cancel). **Confirm**, **Confirm import**. **Expected:** status
  **confirmed**; each section links to its new requirement.
- [ ] **Requirements**: **Regulation 14(6)** is listed; Regulation 14(5) has two wordings.
- [ ] **Change impacts**. **Expected:** an **Overdue** item for Regulation 14(5) with CVP-G01 v1, "Decided on the old
  version ... approved", the word diff thirty -> twenty-one, a **Carry forward** button.
- [ ] **Carry forward** (note optional). **Expected:** "Created: the new pending mapping"; open it: origin "carried
  forward", **Approve** greyed out (you created it).
- [ ] Log out.

## 4. Reviewer A again: the second reviewer for B's work

- [ ] Log in as Reviewer A. **Pending applicability proposals**: B's withdrawal. **Confirm withdrawal**. **Expected:**
  17(1) x SYN-CGL applies again (Coverage: no longer hatched).
- [ ] **All pending**: the carried-forward 14(5) / CVP-G01 mapping. Open it. **Expected:** the requirement says
  twenty-one days, the guideline 30. **Reject**, reason `Still 30 days; 21 required now.` **Expected:** **Coverage**:
  14(5) x SYN-CVP is red (uncovered: every mapping rejected). **Change impacts**, **Resolved**: the 14(5) item.
- [ ] **Dashboard.** **Expected:** "Median review time: Not enough timed decisions yet (n = 2)".
- [ ] Optional, timing: open a pending mapping, switch to another tab for a minute, come back and decide it.
  **Expected:** the time away isn't counted (the timer pauses while the tab is hidden); only the visible time is.
- [ ] Log out.

## 5. Admin (`seed-bot@regbridge.local`)

- [ ] Log in. **Expected:** **Administration** in the menu.
- [ ] **Administration**, **Users**. **Expected:** six accounts; your own row marked (you) with **Deactivate** and
  **Reset password** greyed out (hover or Tab: the reason); the AI service with **Change role** and **Reset password**
  greyed out; Reviewer C **inactive** with **Reactivate**.
- [ ] Filters **Role** = reviewer, **Active** = inactive only. **Expected:** only Reviewer C; the filters stay in the
  address on reload.
- [ ] **Create user**: `reviewer.d@example.in`, `Reviewer D`, role reviewer. **Expected:** "User created" with a
  temporary password, a **Copy** button and "It won't be shown again". Copy it, close. **Expected:** the password is
  gone from the page; Reviewer D listed with **temporary password**.
- [ ] Create the same email again (any case). **Expected:** "User already exists" with an explanation.
- [ ] Private window: log in as Reviewer D with the temporary password. **Expected:** "Set your own password", why,
  and a **Log out** button; the rules checked as you type (try your email: "Not your email" stays unmet). Set
  `a long new phrase 2026`. **Expected:** "Password changed: log in again"; log in with the new password works.
- [ ] Private window: log in as Reviewer D with a wrong password 5 times (wait a minute if "Too many login attempts"
  appears: at most 10 attempts per minute per computer). **Expected:** every failure looks the same; then even the
  right password fails. Admin: Reviewer D shows **locked**.
- [ ] **Unlock** (confirm). **Expected:** Reviewer D can log in again.
- [ ] Reviewer D: **Change role** to viewer (confirm). **Expected:** D's open session ends (their next click goes to
  the login page with the reason).
- [ ] Reviewer D: **Reset password**. **Expected:** a new temporary password shown once.
- [ ] Reviewer D: **History**. **Expected:** created, own password change, wrong passwords, locked, unlocked, role
  changed, password reset, each with who and when.
- [ ] Reviewer D: **Deactivate** (confirm). **Expected:** "Nothing is deleted"; D can't log in; **Reactivate** works.
- [ ] Your own row: **Change role** to reviewer, confirm. **Expected:** refused, "Last active admin ... Make another
  user admin first", nothing changes.
- [ ] **Service accounts**. **Expected:** Synthetic AI service with its demo key (no expiry), active.
- [ ] **Create API key** (label `checklist`, 30 days). **Expected:** "API key created", shown once, with what to do
  with it. **Create API key** again. **Expected:** greyed out: "Already 2 working keys ...".
- [ ] **Revoke** the `checklist` key (confirm). **Expected:** status revoked, by you; **Create API key** available
  again.
- [ ] **Create service account** (`svc-checklist@example.in`, `Checklist service`). **Expected:** listed with no keys.
- [ ] Log out.

## 6. Wrong ways in

- [ ] Log in as **Reviewer C** (`reviewer.c@regbridge.local`). **Expected:** "Login failed", the same message as a
  wrong password (inactive accounts aren't revealed).
- [ ] Log in as Reviewer A in one tab, open a second tab of the same browser, log out in the first. **Expected:** the
  second tab goes to the login page at once ("Logged out ... in another tab").
- [ ] Logged out, open <http://synthetic.localhost:8080/queue> directly. **Expected:** the login page; after logging in, back to
  the queue.
- [ ] Optional (API): `curl -s -H "X-API-Key: rbk_demoaisvc001_SYNTHETIC-demo-key-not-secret-0123456789abc"
  localhost:8080/api/auth/me` **Expected:** the AI service, `"authenticatedBy":"api-key"`; the same key on
  `/api/coverage/summary` **Expected:** 403 (service accounts read only what they match against).

## 7. Real environment (your own real account; nothing is changed)

The real IRDAI data lives in the separate real environment (regbridge). Only read here: nothing in this section
changes the real data. Start it from the RegBridge folder in a second PowerShell window (it builds from the current
code too, and asks for `regbridge_app`'s password), and use a separate browser profile:
`powershell -ExecutionPolicy Bypass -File docs\real-data\run-instance.ps1 -Environment real`

- [ ] Open <http://real.localhost:8081>. **Expected:** the login page with the dark blue **REAL** badge; the demo logins
  (`reviewer.a@regbridge.local`, `RegBridge-Demo-2026`) are refused.
- [ ] Log in with your own account. **Expected:** the **REAL** badge on every page; the banner "Single operator:
  maker-checker stays on. ..." (you are the only active reviewer or admin).
- [ ] **Imports.** **Expected:** one import, **AI-proposed**, confirmed, "0 changed, 94 new, 0 unchanged, 0 retired".
- [ ] Open it. **Expected:** created by the AI service account, confirmed by you on 5 Nov 2026; the circular's PDF with
  SHA-256 2356489207c4...; 94 sections: 93 "found on page n" (pages 138-149), found automatically; Para 14.1 a red
  "not found" with the check's note ("e-proposal form ..." where the document says "e-- proposal form ..."), "Page 143
  as printed" and "Signed off by" you with your reason (page 143, lines 12-13, "e-" plus a line-break hyphen); context
  above each text, greyed out; three AI notes (Para 3.11 "non-participating", Para 14.1 "e-proposal", Para 26.3
  "Quasi-Judicial").
- [ ] **Requirements**, filter **Regulation**: the master circular. **Expected:** 94 requirements over five pages, each
  with a one-line context. Open **Para 3.3**. **Expected:** context "Chapter II: ACTIVITIES PRIOR TO SALE OF INSURANCE
  POLICIES", "Para 3 heading: Prospectus", "Para 3 refers to: refer Regulation 9 (c) of the Regulations", "Para 3
  lead-in: Minimum Information to be given to customers at the time of sale:"; verbatim text "extent of insurance
  cover."; a Source line with the circular's title, the PDF's irdai.gov.in download address (as entered at upload,
  ending "download=true#page=139") and "retrieved 25 Oct 2026". Open **Para 14.1**. **Expected:** its text "... shall
  create an e-proposal form similar to the physical proposal form." and a Source link ending #page=143.
- [ ] Open `D:\Desktop\RegBridge-real-sources\dryrun-2026-11-01.txt`, the dry run made before the submission (the demo
  shows this file, never a live run; to make it again, the command is in the demo script's preparation, step 7).
  **Expected** in the file: "94 proposed sections from pages 138-151"; leftovers only the "Section 2" title and Chapter IX; the cross-check
  line with SHA-256 2356489207c4... and one word, "non-participating" (pdftotext has "nonparticipating").
- [ ] **Switch to the synthetic environment** (header link). **Expected:** the synthetic login page (log in there
  separately); back on <http://real.localhost:8081> your real session is still logged in.

## What it looks like with enough decisions

- [ ] Open `docs/demo/screens/ai-runs-test-data.png` and `dashboard-test-data.png`. **Expected:** a red TEST DATA
  banner; audit precision, miss rate and median review time as "x% (a of b)" / "1 min 58 s (20 timed decisions)".
  They come from an automated test on a throwaway database (`ui/e2e/test-data-figures.e2e.ts`), never from
  regbridge_dev.

## Afterwards

- [ ] Run the reset script again before a demo (this run-through changed the data).
