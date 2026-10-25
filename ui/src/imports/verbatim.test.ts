import { describe, expect, it } from "vitest";
import type { components } from "../api/schema";
import pendingJson from "../test/fixtures/import-pending.json";
import { extractionText, needsSignOff, pageImageUrl, verbatimLabel } from "./verbatim";

type Batch = components["schemas"]["ImportBatchDetail"];
const pending = pendingJson as unknown as Batch;
const item = pending.items[0]!;

describe("the verbatim check in words", () => {
  it("names the page or pages a found text is on, and plain text has no page", () => {
    expect(verbatimLabel(item)).toBe("found");
    expect(verbatimLabel({ ...item, page: 142, verbatim: { ...item.verbatim!, pageTo: 142 } })).toBe("found on page 142");
    expect(verbatimLabel({ ...item, page: 101, verbatim: { ...item.verbatim!, pageTo: 102 } })).toBe("found on pages 101-102");
    expect(verbatimLabel({ ...item, verbatim: { ...item.verbatim!, status: "not_checked" } })).toBe("not checked");
    expect(verbatimLabel({ ...item, verbatim: null })).toBe("-");
  });

  it("asks for a sign-off only where the check could not confirm the text", () => {
    expect(needsSignOff(item)).toBe(false);
    expect(needsSignOff({ ...item, verbatim: { ...item.verbatim!, status: "not_found" } })).toBe(true);
    expect(needsSignOff({ ...item, verbatim: { ...item.verbatim!, status: "not_checked" } })).toBe(true);
    expect(needsSignOff({ ...item, verbatim: null })).toBe(false);
  });

  it("links page images only for a PDF's real pages", () => {
    const pdf = { ...pending.document!, contentType: "application/pdf", pageCount: 3 };
    expect(pageImageUrl(pdf, 2)).toBe(`/api/documents/${pdf.id}/pages/2/image`);
    expect(pageImageUrl(pdf, 4)).toBeNull();
    expect(pageImageUrl(pdf, null)).toBeNull();
    expect(pageImageUrl(pending.document, 1)).toBeNull();   // the demo amendment is plain text
  });

  it("says what extracting the document's text gave", () => {
    expect(extractionText(pending.document)).toBe("text extracted (1 page): every section is checked against it");
    expect(extractionText({ ...pending.document!, textExtraction: "not_permitted", pageCount: 45 }))
      .toContain("forbid extracting its text (45 pages)");
    expect(extractionText({ ...pending.document!, textExtraction: null })).toContain("stored before text extraction");
  });
});
