# Import demo (about two minutes)

A ready-made, **fictitious** amendment for the regulation import, on the synthetic data in `regbridge_dev` only. It
changes one section and adds one:

| Section | What happens |
|---|---|
| Regulation 14(5) | **changed**: "thirty days" becomes "twenty-one days" (the old wording is superseded; its approved mappings become change impacts) |
| Regulation 14(6) | **new**: the insurer updates the claimant at least every fifteen days |
| the other six sections of SYN-IRA/REG/2025/03 | not in the batch, so they stay current (nothing is retired) |

File: [SYN-IRA-REG-2025-03-amendment-2026.txt](SYN-IRA-REG-2025-03-amendment-2026.txt) (plain text; the import
accepts PDF, HTML or text up to 20 MB).

## Steps

1. Log in as **Reviewer A** (`reviewer.a@regbridge.local`, demo password `RegBridge-Demo-2026`) and open **Imports**,
   then **New import**.
2. **Upload** the file above with
   - Source URL: `https://regulator.example.invalid/regulations/2026/ppi-amendment.txt`
   - Retrieved on: today
3. **Regulation:** `SYN-IRA/REG/2025/03`.
4. **Sections:** two rows. Copy each text exactly (verbatim, including the `[FICTITIOUS TEXT FOR TESTING]` prefix):

   **Row 1** - Section: `Regulation 14(5)`

   ```text
   [FICTITIOUS TEXT FOR TESTING] The insurer shall settle or reject a claim within twenty-one days of receipt of the survey report or the last necessary document, whichever is later. Where payment is delayed beyond this period, the insurer shall pay interest at a rate of two per cent above the bank rate for the period of delay.
   ```

   **Row 2** - Section: `Regulation 14(6)`

   ```text
   [FICTITIOUS TEXT FOR TESTING] Until a claim is settled or rejected, the insurer shall inform the claimant in writing of the status of the claim at least once every fifteen days.
   ```

   Retire sections: leave empty.
5. **Create import.** The preview shows 1 changed (the word diff: `thirty` struck through, `twenty-one` added), 1 new,
   and, for the changed section, how many approved mappings and not-applicable decisions it will put up for
   reassessment. The six sections not in the batch stay current.
6. Log out, log in as **Reviewer B** (`reviewer.b@regbridge.local`), open the pending import and **Confirm** it
   (maker-checker: Reviewer A can't confirm their own import; the button says why).
7. Show the result: **Requirements** lists Regulation 14(6) and the new 14(5) wording (its page shows the version
   history with the diff); **Change impacts** lists the approvals made on the old 14(5) wording, overdue.

## Repeating the demo

The import is real: once confirmed, the new wording is current and the document can't be imported again (uploading
the same bytes is refused with 409, naming the stored document). To run the demo again, reset the demo database
(about 2 minutes; stop your backend first, the script refuses while anything is connected):

```powershell
powershell -ExecutionPolicy Bypass -File docs\demo\reset-demo.ps1
```

It rebuilds `regbridge_dev` (never the real-data `regbridge`), migrates it, loads the seed, runs the AI service once
(so the audit sample has items) and prints the demo logins. Passwords come from `PGPASSWORD_SUPERUSER`,
`FLYWAY_PASSWORD` and `DB_PASSWORD`, or are asked for. Without a reset, reject or cancel the batch instead of
confirming it (a rejected or cancelled batch leaves the document free for a new batch).

Never upload this file into the real-data database `regbridge`: it is synthetic, and the database refuses it anyway
(the data-kind guard).
