# Real-data sources

The documents RegBridge's real environment uses. **Only these links and fingerprints are in Git.** The files
themselves are third-party copyright (IRDAI, the insurer): they are kept outside the repository
(`D:\Desktop\RegBridge-real-sources`, with a local `sources.txt`) and stored only in the real database (regbridge),
where the app keeps each upload with its SHA-256. Anyone can check a copy against the fingerprint below:
`Get-FileHash -Algorithm SHA256 <file>` (PowerShell).

Acknowledgement shown with requirement text (agreed 2026-10-25):

- IRDAI: Source: Insurance Regulatory and Development Authority of India (IRDAI), "‹title›", ‹URL›, retrieved
  ‹date›. Reproduced verbatim.
- Insurer: Source: ‹insurer›, "‹title›" (UIN ‹UIN›), ‹URL›, retrieved ‹date›. Reproduced verbatim for internal analysis
  only.

## Regulation

| Document | Publisher | Reference | Retrieved | SHA-256 |
|---|---|---|---|---|
| [Master Circular on Protection of Policyholders' Interests](https://irdai.gov.in/document-detail?documentId=5625747) (download: the PDF linked from that page on irdai.gov.in) | IRDAI | IRDAI/PP&GR/CIR/MISC/117/9/2024, 5 September 2024 | 25 Oct 2026 | `2356489207C4959EF14206F3FD15A4415580CB35A6ADE00F788777417DE8B00E` |

203 pages, text-based, bilingual: the Hindi version (pages 7-98), then the English version (pages 99-203), which is
the verbatim source. Its PDF metadata names Cyril Amarchand Mangaldas as author (created 17 January 2025); the file was
downloaded from irdai.gov.in.

## Product: ICICI Lombard Elevate (retail health, indemnity)

UIN **ICIHLIP27057V062627** (the same version on every page of all three documents), product code 4225. None of the
three PDFs is encrypted: their text may be extracted (checked 2026-10-27).

| Document | Pages | Retrieved | SHA-256 |
|---|---|---|---|
| [Elevate - Policy Wordings](https://www.icicilombard.com/docs/default-source/default-document-library/elevate.pdf) | 111 | 26 Oct 2026 | `C11B19F743F2DD5D05BE21C38290148AB5C4C38E415336F0085E77BF739659A8` |
| [Elevate - Customer Information Sheet / Know Your Policy](https://www.icicilombard.com/docs/default-source/default-document-library/elevate-cis8c0007ff45fd68ff8a0df0055f9cca66.pdf) | 16 | 26 Oct 2026 | `8D9E3D1B342E8296B703BA2943AE2B10D315B266F1C4976C173E87B397A67FC8` |
| [Elevate - Prospectus](https://www.icicilombard.com/docs/default-source/default-document-library/elevate-prospectus_.pdf) | 70 | 26 Oct 2026 | `65AE80475D55CC230112C7D560AF14E7B77AD3CF470CE51E3CCC1121BDA4CD46` |

Publisher: ICICI Lombard General Insurance Company Limited. Internal use only.

## Not used

An earlier insurer choice (Care Health, Care Supreme) was dropped: its PDFs are encrypted and forbid extracting text.
