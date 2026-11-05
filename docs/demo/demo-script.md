# RegBridge demo script (15 minutes, plus 3 for real data)

A live demo in story order: steps 1-6 on synthetic data, step 7 on the real IRDAI circular in the separate real
environment. The end-to-end test `ui/e2e/demo-story.e2e.ts` runs steps 1-6 (on a throwaway database) and checks every
*what you see*, so they stay true; step 7 uses your real database, so it is checked by hand (docs/demo/checklist.md,
section 7). **What to click** is in bold, *what you see* in italics, and
"> Say:" lines are suggested words (adapt them freely). Times are a budget, not a stopwatch.

**The story:** an AI suggests which insurer documents meet which regulatory requirements; humans decide, and nobody
approves their own work; the coverage report shows the gaps; then the regulator amends a rule, RegBridge shows which
earlier approvals no longer hold, and a reviewer finds that a guideline has stopped complying.

## Before the audience arrives (10 minutes)

1. Stop the synthetic instance (and any development backend) if it runs, then reset the demo database (about 2
   minutes): `powershell -ExecutionPolicy Bypass -File docs\demo\reset-demo.ps1`
   It ends with *the demo logins* and *audit sample: 1 pending suggestion(s)*.
2. Start the synthetic environment, from the RegBridge folder in its own PowerShell window (it builds the UI and the
   jar from the current code, then asks for the `regbridge_app` and `regbridge_owner` passwords):
   `powershell -ExecutionPolicy Bypass -File docs\real-data\run-instance.ps1 -Environment synthetic`
   Open <http://synthetic.localhost:8080>.
3. Use **two browser profiles** (or a normal and a private window) side by side: left = **Reviewer A**
   (`reviewer.a@regbridge.local`), right = **Reviewer B** (`reviewer.b@regbridge.local`); password
   `RegBridge-Demo-2026` for both. Log both in now. (One browser shares one session across its tabs, so two people
   need two profiles.)
4. Keep `docs/demo/SYN-IRA-REG-2025-03-amendment-2026.txt` and `docs/demo/README.md` (the two rows to paste) open.
5. Zoom the browser to 110-125 %, close other tabs, turn on Windows "Do not disturb".
6. For step 7 (real data), start the real environment in a second PowerShell window from the RegBridge folder (it
   builds from the current code too, and asks for `regbridge_app`'s password):
   `powershell -ExecutionPolicy Bypass -File docs\real-data\run-instance.ps1 -Environment real`
   Open <http://real.localhost:8081> in a **third browser profile** and log in with your own real account.
7. Open the saved cross-check output for step 7.3 (it is shown from a file, never run live):
   `D:\Desktop\RegBridge-real-sources\dryrun-2026-11-01.txt`, the dry run made just before the import was submitted.
   It holds the circular's text, so it stays outside the repository. Open it in an editor at the line starting
   "cross-check against pdftotext", ready to show. If the file is missing, make it again (a dry run creates nothing),
   in `ai-service`, with the circular's document id (`psql -U regbridge_owner -d regbridge -c "select id from source_document"`):
   `$env:REGBRIDGE_AI_ENV_FILE = ".env.real"`;
   `$pdf = "D:\Desktop\RegBridge-real-sources\irdai-master-circular-ppi-2024-09-05.pdf"`;
   `.venv\Scripts\regbridge-ai propose-sections <document id> --from-page 138 --to-page 151 --pdf $pdf > D:\Desktop\RegBridge-real-sources\dryrun-2026-11-01.txt`
   (pages 138-151 are all of Section 2: Chapters I-VIII on 138-150, then Chapter IX's repeal list, which the splitter
   leaves out).

## 1. The AI suggests (2 min) - Reviewer A

1. **Dashboard** (home). *Review: mappings waiting, the audit sample count; coverage bar; change impacts; AI
   suggestions per model version, both labelled synthetic; "Median review time: Not enough timed decisions yet
   (n = 0)".*
   > Say: Everything here is fictitious: a made-up regulator, SYN-IRA, standing in for IRDAI, and three made-up
   > products. The AI service runs locally on CPU; no regulation or document text leaves the machine.
2. **Review queue**. *It opens on the "Audit sample" tab: one suggestion, marked "Audit sample".*
   > Say: Every AI run marks a random 20 % of its suggestions as the audit sample. Reviewers decide these first, all
   > of them, so the AI can be evaluated without our choices biasing it.
3. **All pending** tab, then hover the **Conflict** badge on **Regulation 11(3)** with **CGL-G02 v1**. *"Figures
   differ ... 15 days vs 14 days".*
4. Click **Regulation 11(3)** on that row (the mapping detail). *The requirement and the guideline side by side;
   "fourteen" and "15 days" marked in yellow; the AI's rationale; the history.*
   > Say: The AI found the right document but the wrong number. In RegBridge, approved means the artifact addresses
   > the requirement and complies with it, so this one gets rejected, and coverage will show the gap.
5. **How to read this page** (top) for a second, then close it.
   > Say: Every page explains itself: every column, badge and colour has a definition on hover.

## 2. A human decides, never their own work (2.5 min) - Reviewer B (right window)

1. **Review queue**, **All pending**. On **Regulation 11(3) / CGL-G02 v1**: **Reject**, reason
   `Addresses grievances but promises 15 days; the requirement says 14.` **Reject**. *A note "Rejected" (top right).*
2. On **Regulation 14(5) / CVP-G01 v1** (SYN-CVP, the motor claims survey and settlement guideline, 85 %): click
   **Regulation 14(5)** to open it. *The requirement: settle or reject within thirty days; the guideline: "Settle or
   reject within 30 days".*
3. **Approve**, comment `Settles within 30 days, as required.` **Approve**. *"approved by Synthetic Reviewer B"; the
   history adds "Approved by Synthetic Reviewer B with comment ...".*
   > Say: Decided on this page, so RegBridge also kept how long I looked at it: the visible time since the page
   > opened (it pauses when the tab is hidden). That's how we'll measure time saved. The decision from the queue list a
   > moment ago isn't timed.
   > Say: The history comes from an audit log the database writes itself, on every change. The application can't
   > skip it, and it can't delete anything: its database role has no DELETE right.
4. Left window (Reviewer A): **Administration** isn't in A's menu either.
   > Say: Roles are enforced on the server. Maker-checker (nobody approves their own work) is enforced three times:
   > the button explains it, the service refuses it, and a database constraint refuses it. We'll see it in a minute.

## 3. The coverage report shows the gaps (2 min) - Reviewer B

1. **Coverage**. *A matrix: every current requirement x every product; green covered, yellow pending, red uncovered,
   grey hatched not applicable. **Regulation 14(5) x SYN-CVP** is green now.*
   > Say: Covered means an approved mapping to an artifact in force on the date shown. Change the date and you see
   > coverage as it will be when new versions take effect.
2. Click a **red** cell (e.g. **Regulation 17(1) x SYN-CGL**). *The reason (e.g. no mapping at all), the counts,
   the applicability of this pair, with "Propose not applicable".*
   > Say: A gap is either missing work or a requirement that doesn't apply. "Not applicable" also needs two people:
   > one proposes with a reason, a different reviewer confirms.
3. Click a **grey hatched** cell (e.g. **Para 3.2 x SYN-CGL**). *Not applicable, confirmed, with the reason and who
   proposed and confirmed it.* Close.

## 4. The regulator amends a rule (3 min) - Reviewer A, then Reviewer B

1. Left (Reviewer A): **Imports**, **New import**. **File:** the amendment
   (`SYN-IRA-REG-2025-03-amendment-2026.txt`), **Source URL**
   `https://regulator.example.invalid/regulations/2026/ppi-amendment.txt`, **Retrieved on** today, **Upload**.
   *"Stored: ... SHA-256 ...".*
2. **Regulation it amends:** `SYN-IRA/REG/2025/03`. **Section 1** `Regulation 14(5)` with its text, **Add a section**,
   **Section 2** `Regulation 14(6)` with its text (copy both from docs/demo/README.md, step 4). **Create import**.
3. *The preview: "1 changed", "1 new"; in 14(5) "thirty" struck through and "twenty-one" added; "1 approved mapping(s)
   ... to reassess" (the one Reviewer B just approved); the six other sections stay current.*
   > Say: The text is stored verbatim, never edited; changed wording becomes a new version, and nothing changes until
   > a second reviewer confirms.
4. Hover **Confirm**. *Greyed out: "You created this import: a different reviewer must confirm or reject it".*
5. Right (Reviewer B): **Imports**, the pending import, **Confirm**, **Confirm import**. *Status confirmed.*

## 5. Change impacts and carry forward (3 min) - Reviewer A, then Reviewer B

1. Left (Reviewer A): **Change impacts**. *Open items by urgency, among them an **Overdue** item: Regulation 14(5)
   with CVP-G01 v1, "Decided on the old version: approved by Synthetic Reviewer B", and the word diff thirty ->
   twenty-one.*
   > Say: Every approval on wording that has been replaced needs another look. Nobody has to remember which ones:
   > RegBridge computes them from the history.
2. **Carry forward**, note `Wording changed to 21 days: check the guideline.` **Carry forward**. *"Created: the new
   pending mapping".* Click that link.
   > Say: Carry forward never approves anything: it proposes the old decision again on the new wording, as a pending
   > mapping that another reviewer must decide.
3. Hover **Approve** (Reviewer A). *Greyed out: Reviewer A created it (maker-checker).*
4. Right (Reviewer B): **Review queue**, **All pending**, open **Regulation 14(5) / CVP-G01 v1** (origin "carried
   forward"). *The requirement now says twenty-one days; the guideline still says 30.* **Reject**, reason
   `The guideline still allows 30 days; the amendment requires 21.` **Reject**.
5. **Coverage**. *Regulation 14(5) x SYN-CVP is red now: the amendment created a compliance gap, and it is visible.*
   > Say: That's the point of RegBridge: a regulation changed, and within minutes we know which product document no
   > longer complies, who decided what, and why.

## 6. Does the AI learn, and how do we know? (2.5 min) - either reviewer

1. **AI runs**. *Per model version: suggestions pending, approved, rejected, "approved of decided" with its counts
   (synthetic-mapper 0.1: "83% (10 of 12)" after step 2); **Audit precision** and **Median review time** "Not enough
   decisions yet (n = ...)"; **Miss rate** "Not enough decisions yet (n = ...)".*
   > Say: "Approved of decided" looks good, but it only counts what reviewers chose to decide. The honest figure is
   > the audit precision: approved out of the random audit sample. And the miss rate: how often a reviewer had to add
   > by hand what the AI didn't suggest. With a handful of decisions any percentage would look precise and mean
   > nothing, so RegBridge shows a figure only from 10 decisions, and we never invent decisions to fill it.
2. Show **what it looks like with enough decisions**: [docs/demo/screens/ai-runs-test-data.png](screens/ai-runs-test-data.png)
   and [docs/demo/screens/dashboard-test-data.png](screens/dashboard-test-data.png) (open them before the demo).
   *Marked TEST DATA: an automated test made the decisions on a throwaway database.*
   > Say: This is test data, not a measurement: it shows the shape of the figures, each with its count. With real
   > reviewers, the median review time compared with a manual baseline gives an estimate of time saved; on one
   > person and synthetic data it would only be indicative.
3. Click a run on **AI runs**: what it suggested and what it skipped, and why.
4. **AI evidence**. *The simulation report: a made-up world with known answers.*
   > Say: Reviewers' decisions train the next model, and a new model replaces the old one only if it beats it on the
   > random audit sample. The simulation shows why: judging on decisions chosen by uncertainty promoted a worse model
   > (run 1); the audit sample fixed it (run 3), and conflicts always reach reviewers (run 4). It's evidence about the
   > method, not accuracy on real IRDAI text.
5. Close: what's next (docs/limitations-and-next-steps.md): real IRDAI data (a daily watcher, AI section splitting,
   reviewer-confirmed imports) after the copyright check, a time-saved measurement with real reviewers, deployment
   hardening, the model registry in the app.

## 7. Real data: the IRDAI master circular (3 min) - your own real account

Steps 1-6 are synthetic. This step shows the same machinery on a real IRDAI document, in the separate real
environment. Nothing here is decided live: the AI service proposed the import on 1 Nov 2026 and you confirmed it on
5 Nov 2026. If the slot is 15 minutes, shorten
step 6 (skip 6.3) and close with 6.5 after this step.

1. **Third browser profile**, <http://real.localhost:8081>. *The header badge is **REAL** (dark blue), not
   SYNTHETIC; a banner: "Single operator: maker-checker stays on. ..."*
   > Say: This is a second instance of the same app with its own database, users and AI key. Real and synthetic data
   > never meet: the database says which kind it holds, and the app refuses to start on the wrong one.
2. **Imports**. *One import, marked **AI-proposed**, status confirmed, "0 changed, 94 new, 0 unchanged, 0 retired".*
   Open it. *"Created by" your AI service account, "- confirmed by" you; the document (the circular's PDF, its SHA-256);
   94 sections: 93 with **found on page n** (pages 138-149), found automatically; Para 14.1 with a red **not found**,
   the check's note ("then the item says "e-proposal form ..." where the document says "e-- proposal form ..."), the
   link "Page 143 as printed" and "Signed off by" you on 5 Nov 2026 with your reason; above each text, greyed out, its
   **Context (not part of the requirement's text)**; three notes from the AI service: line-end hyphens in Para 3.11
   ("non-participating"), Para 14.1 ("e-proposal") and Para 26.3 ("Quasi-Judicial").*
   > Say: The AI service read the circular's text and proposed its 94 sections. It is the maker; I am the checker, so
   > even as the only reviewer I can confirm it without approving my own work. Every section's text was checked word
   > for word against the PDF, and the headings and lead-ins a list item needs are kept as context, never mixed into
   > the requirement's text.

   I can confirm this import alone because the AI service is its maker and I am only its checker; a manual mapping I
   create makes me its maker, and nobody checks their own work, so that needs a second reviewer (the server refuses
   with 403, and the database refuses it too).
   > Say (pointing at Para 14.1): One section the automatic check could not confirm. The PDF breaks "e-proposal" at a
   > line end with a second hyphen, and the check that ran at submission didn't handle that yet. The result is stored
   > as it was, never re-run, so I compared the section with page 143 myself and signed it off with my reason, which
   > is recorded with my name and the time.
3. **The cross-check**: show the saved dry-run output (`dryrun-2026-11-01.txt`, opened before the audience arrived;
   don't run it live). *94 proposed sections, the text coverage, and "cross-check against pdftotext (..., SHA-256 2356...):
   1 word(s) ...": only "non-participating".* That one warning is expected: the PDF prints "non-" at the end of a line
   and "participating" on the next, pdftotext joins the halves without the hyphen ("nonparticipating") while our
   extraction keeps it, and the page itself shows the hyphenated word, so the stored text is right and only the two
   extractions differ on that hyphen.
   > Say: Our own text extraction feeds both the split and the verbatim check, so a mistake in it could pass
   > unnoticed. The cross-check compares every word with a second, independent extraction of the same PDF. Once a dry
   > run showed words run together; this check is what makes that visible before anything is imported.
4. **Requirements**, **Regulation** filter: the master circular. *Its 94 requirements, five pages of 20, each with a
   one-line context.* Open **Para 3.3**. *Context: Chapter II's title, "Para 3 heading: Prospectus", "Para 3 refers to:
   refer Regulation 9 (c) of the Regulations", "Para 3 lead-in: Minimum Information to be given to customers at the
   time of sale:"; verbatim text "extent of insurance cover."; Source: the circular's title, the PDF's address on
   irdai.gov.in as entered at upload with #page=139 added, retrieved 25 Oct 2026.* (Don't click the link live: it is
   IRDAI's download address, ending "download=true", so the browser may save the PDF instead of opening page 139.)
   > Say: Stored exactly as printed, never edited, with where it came from and when. Next: an insurer's product, so the
   > AI can suggest which clauses meet these requirements (docs/limitations-and-next-steps.md).

## If something goes wrong

- **Login fails for everyone**: the reset didn't finish, or the backend points at another database. Re-run the reset.
- **The audit sample is empty**: the reset ran without the AI service (`-SkipAi`, or no `ai-service/.venv`). Start in
  "All pending" instead.
- **"Import pending" on Create import**: an earlier import waits. Open it from Imports and cancel it (as its creator).
- **"Document already exists" on Upload**: the amendment was uploaded before; click **Use the stored document**.
- **The real instance refuses to start**: it prints "APPLICATION FAILED TO START" with the reason (a database that
  is behind: run Migrate; the wrong database or time zone). Show step 7 from the saved dry run and screenshots instead.
- **The dry run fails on the real API key while preparing**: check `ai-service\.env.real` and that the key hasn't
  expired (Administration > Service accounts). During the demo the dry run is never run, only its saved output shown.
- **Anything else**: switch to the backup video.

## Recording a backup video

Record the full demo once, after a fresh reset, so a live failure costs nothing.

1. **Tool**: OBS Studio (free, obsproject.com) or the Windows Snipping Tool's screen recording. Record one browser
   window (or a 1920 x 1080 display region) at 30 fps, with your microphone; test the sound level first.
2. **Prepare**: run the reset script; start the synthetic environment (Before the audience arrives, step 2); two browser profiles side by side (or one at a time,
   switching with the profile picker); zoom 110-125 %; notifications off; nothing personal on screen (the demo
   passwords are synthetic and documented, so showing them is fine).
3. **Record in six clips**, one per step above, each starting from the page the step starts on. A mistake costs one
   clip, not the whole video. The steps change data in order: a retake of step 4 or later needs a reset first (or
   accept the extra import and impacts).
4. **Check**: watch it through once at normal speed; the text must be readable at 100 % playback on a projector.
5. **Keep**: export MP4 (H.264), about 15 minutes; keep a copy on the laptop *and* a USB stick; don't depend on the
   network during the demo.
