# Importing the master circular (real environment)

The first real regulation: the IRDAI Master Circular on Protection of Policyholders' Interests (2024), Section 2
(Chapters I-VIII, pages 138-151 of the PDF). The AI service proposes the sections from the stored document's text and
creates the import as its maker; you check it and confirm it. Because the AI service is the maker, one reviewer is
enough here: maker-checker holds (the AI never confirms, rejects or cancels).

Section 1 (Parts A-C, pages 99-137) is left out on purpose: it is the policyholder-facing summary of Section 2's duties,
so importing it would duplicate requirements. Chapter IX (the list of repealed circulars) and the schedules are left
out too.

## 1. Bring the real instance to V15

V14 (the AI service as maker of import batches) and V15 (requirement context) must be applied before the new jar
starts: SchemaGuard refuses otherwise. Stop the real instance, then follow setup.md step 2 (Migrate, then `docs\db\runtime-role.sql`), then start
it again with `run-instance.ps1 -Environment real` (step 4). Take a backup first (step 8).

## 2. Create the regulator (once)

The real database has no regulator yet. Logged in as the real admin, open <http://real.localhost:8081/swagger-ui.html>,
**POST /api/admin/regulators**, *Try it out*, with:

```json
{ "code": "IRDAI", "name": "Insurance Regulatory and Development Authority of India", "website": "https://irdai.gov.in" }
```

201 means it exists (409 regulator-already-exists if it was created before).

## 3. Upload the circular

**Regulation imports > New import**: upload `irdai-master-circular-ppi-2024-09-05.pdf` from
`D:\Desktop\RegBridge-real-sources`, source URL <https://irdai.gov.in/document-detail?documentId=5625747>, retrieved
25 Oct 2026. After the upload the page shows the **Document id** and "text extracted (203 pages)". Copy the id; you
don't need to fill in step 2 of the page.

Check the fingerprint shown starts like the one in `sources.md` (`2356489207c4...`).

## 4. Let the AI service propose the sections

First a dry run (prints the proposals, the text coverage and a random sample; nothing is created):

```powershell
cd ai-service
$env:REGBRIDGE_AI_ENV_FILE = ".env.real"
.venv\Scripts\regbridge-ai propose-sections <document id> --from-page 138 --to-page 151 --sample 10
```

Expect 94 proposed sections, each with its context (headings, cross-references, lead-ins), and as leftover
passages only the "Section 2" title and Chapter IX's repeal list. Then
create the import (same pages, plus the new regulation's details):

```powershell
.venv\Scripts\regbridge-ai propose-sections <document id> --from-page 138 --to-page 151 --submit `
  --regulator-code IRDAI --citation "IRDAI/PP&GR/CIR/MISC/117/9/2024" `
  --title "Master Circular on Protection of Policyholders' Interests" `
  --url "https://irdai.gov.in/document-detail?documentId=5625747" `
  --doc-type master_circular --published-date 2024-09-05
```

Add `--effective-date YYYY-MM-DD` if you have confirmed the date it took effect (the circular's own text). It prints
`import <id> created (pending, ai_suggested)` and the verbatim check's counts (expected: found 94; the check covers
each section's context pieces too).

## 5. Check and confirm

**Regulation imports**: the import is marked **AI-proposed**. Open it and check:

- every section's text against the PDF (the page image link next to each section), at least a sample (the dry run's
  `--sample 10` gives ten at random). Above each text, greyed out, is its **context** (chapter title, headings,
  cross-references, the lead-in a list item completes): check that it reads right with the text, e.g. Para 3.3 "extent
  of insurance cover." under "Para 3 lead-in: Minimum Information to be given to customers at the time of sale:";
- any **Note from** the AI service: a hyphen kept at a line end, where only the page shows whether the word has its
  own hyphen. In Section 2 there are two, "Quasi-Judicial" (Para 26) and "non-participating", both hyphenated words, so
  the kept hyphen is right. Were one wrong, reject the import with the section named: the text is stored verbatim and
  never edited, so the fix is a corrected import (by a second reviewer as maker, or a splitter fix), not an edit;
- any section the verbatim check could not confirm: it needs your sign-off with a reason.

Then **Confirm** (or **Reject** with a reason: nothing changes, and the AI service can propose again). An AI-proposed
import can't be cancelled. After confirmation the 94 requirements are current; take a backup (setup.md step 8).
