import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it } from "vitest";
import type { components } from "../api/schema";
import confirmedJson from "../test/fixtures/import-confirmed.json";
import pendingJson from "../test/fixtures/import-pending.json";
import importsJson from "../test/fixtures/imports.json";
import regulationsJson from "../test/fixtures/regulations.json";
import { fill } from "../test/fill";
import { renderApp } from "../test/render";
import { backend, problem, resetBackend, REVIEWER, server } from "../test/server";
import { uploaded } from "../test/imports";
import { indiaMidnight, retireList } from "./NewImportPage";

type Batch = components["schemas"]["ImportBatchDetail"];

// real answers from the import demo on a throwaway database (e2e/demo-story.e2e.ts captures them)
const pending = pendingJson as unknown as Batch;
const confirmed = confirmedJson as unknown as Batch;
const REVIEWER_B = { ...REVIEWER, id: "0b4b4b5e-bbbb-4c4c-8d8d-00000000000b", email: "reviewer.b@regbridge.local",
  displayName: "Synthetic Reviewer B" };

/** Mantine's FileInput: its label belongs to a button; the file goes into the hidden file input. */
async function fileInput(): Promise<HTMLInputElement> {
  await screen.findByText("1. The regulation document");
  return document.querySelector('input[type="file"]') as HTMLInputElement;
}

beforeEach(() => {
  resetBackend();
  backend.user = REVIEWER;
});

describe("small helpers", () => {
  it("a date picked in India starts at 18:30 UTC the day before", () => {
    expect(indiaMidnight("2026-10-20")).toBe("2026-10-19T18:30:00.000Z");
  });

  it("retire sections: one per line, trimmed, blank lines dropped", () => {
    expect(retireList(" Regulation 9(1) \n\n  Regulation 9(2)\n")).toEqual(["Regulation 9(1)", "Regulation 9(2)"]);
    expect(retireList("")).toEqual([]);
  });
});

describe("imports", () => {
  it("lists the imports with their status and section counts", async () => {
    renderApp("/imports");
    const table = await screen.findByRole("table", { name: "Imports" });
    expect(within(table).getAllByRole("row")).toHaveLength(importsJson.items.length + 1);
    expect(within(table).getByText("1 changed, 1 new, 0 unchanged, 0 retired")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "New import" })).toHaveAttribute("href", "/imports/new");
  });

  it("previews a pending import: the changed section's word diff, the new one, what stays current, the impact", async () => {
    renderApp(`/imports/${pending.id}`);
    const table = await screen.findByRole("table", { name: "Sections in this import" });
    expect(screen.getByText("thirty", { selector: "del" })).toBeInTheDocument();
    expect(screen.getByText("twenty-one", { selector: "ins" })).toBeInTheDocument();
    const changed = pending.items.find((item) => item.action === "changed")!;
    expect(within(table).getByText(`${changed.impactPreview!.pendingMappings} pending mapping(s) on the old wording`,
      { exact: false })).toBeInTheDocument();
    // the sections not in the batch stay current
    expect(screen.getByText(pending.notInBatch.map((section) => section.section).join(", "))).toBeInTheDocument();
    expect(screen.getByRole("link", { name: pending.document!.fileName! }))
      .toHaveAttribute("href", `/api/documents/${pending.document!.id}/content`);
  });

  it("its creator can't confirm or reject it (maker-checker, with the reason) but may cancel it", async () => {
    let cancelled: unknown = null;
    server.use(http.post("/api/imports/:id/cancel", async ({ request }) => {
      cancelled = await request.json();
      return HttpResponse.json({ ...pending, status: "cancelled" });
    }));
    renderApp(`/imports/${pending.id}`);
    const confirm = await screen.findByRole("button", { name: "Confirm" });
    expect(confirm).toHaveAttribute("aria-disabled", "true");
    expect(confirm).toHaveAccessibleDescription(/a different reviewer must confirm or reject it/);
    const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "Cancel import" }));
    const dialog = await screen.findByRole("dialog", { name: "Cancel import" });
    await user.click(within(dialog).getByRole("button", { name: "Cancel import" }));
    await waitFor(() => expect(cancelled).toEqual({ comment: null }));
  });

  it("an AI-proposed import: badged, its notes shown, any reviewer may confirm it, nobody cancels it", async () => {
    // the real pending batch, as if the AI service had proposed it with a note on its first section
    const note = "line-end hyphen kept in \"com-municated\": check against the page";
    const variant: Batch = { ...pending, origin: "ai_suggested",
      createdBy: { id: "72bda4cd-8b65-54ca-a88c-f2beef0eb6dc", name: "Synthetic AI service" },
      items: pending.items.map((item, index) => (index === 0 ? { ...item, origin: "ai_suggested", makerNote: note,
        context: [{ kind: "lead_in" as const, label: "Regulation 14", text: "The insurer shall, in every claim:" }] }
        : { ...item, origin: "ai_suggested" })) };
    server.use(http.get("/api/imports/:id", () => HttpResponse.json(variant)));
    renderApp(`/imports/${pending.id}`);

    expect(await screen.findByText("AI-proposed")).toBeInTheDocument();
    const table = await screen.findByRole("table", { name: "Sections in this import" });
    expect(within(table).getByText(`: ${note}`, { exact: false })).toBeInTheDocument();
    expect(within(table).getByText("Note from Synthetic AI service")).toBeInTheDocument();
    expect(within(table).getByText("Context (not part of the requirement's text)")).toBeInTheDocument();
    expect(within(table).getByText("Regulation 14 lead-in:")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Confirm" })).not.toHaveAttribute("aria-disabled");
    const cancel = screen.getByRole("button", { name: "Cancel import" });
    expect(cancel).toHaveAttribute("aria-disabled", "true");
    expect(cancel).toHaveAccessibleDescription(/proposed this import: it can't be cancelled; reject it instead/);
  });

  it("the import list marks AI-proposed imports", async () => {
    server.use(http.get("/api/imports", () => HttpResponse.json({ ...importsJson,
      items: importsJson.items.map((row, index) => (index === 0 ? { ...row, origin: "ai_suggested" } : row)) })));
    renderApp("/imports");
    const table = await screen.findByRole("table", { name: "Imports" });
    expect(within(table).getAllByText("AI-proposed")).toHaveLength(1);
  });

  it("a second reviewer confirms it; a rejection needs a reason; a stale import is explained", async () => {
    backend.user = REVIEWER_B;
    const sent: { path: string; body: unknown }[] = [];
    server.use(http.post("/api/imports/:id/:verdict", async ({ params, request }) => {
      sent.push({ path: String(params.verdict), body: await request.json() });
      return params.verdict === "confirm"
        ? problem(409, "import-stale", "Import stale", "The regulation changed after the import was created.")
        : HttpResponse.json(confirmed);
    }));
    renderApp(`/imports/${pending.id}`);
    const user = userEvent.setup();
    expect(await screen.findByRole("button", { name: "Cancel import" })).toHaveAttribute("aria-disabled", "true");
    await user.click(screen.getByRole("button", { name: "Confirm" }));
    let dialog = await screen.findByRole("dialog", { name: "Confirm import" });
    expect(dialog).toHaveTextContent("1 new section(s) become current, 1 changed wording(s) supersede the old ones");
    await user.click(within(dialog).getByRole("button", { name: "Confirm import" }));
    expect(await within(dialog).findByRole("alert")).toHaveTextContent("Reject or cancel it and create a new one");
    await user.click(within(dialog).getByRole("button", { name: "Cancel" }));

    await user.click(screen.getByRole("button", { name: "Reject" }));
    dialog = await screen.findByRole("dialog", { name: "Reject import" });
    expect(within(dialog).getByRole("button", { name: "Reject import" })).toBeDisabled();
    // filled in one event (see fill): typed key by key, this test went past its time limit under the full suite
    await fill(user, within(dialog).getByLabelText(/^Reason/), "Section 14(6) is missing its last sentence.");
    await user.click(within(dialog).getByRole("button", { name: "Reject import" }));
    await waitFor(() => expect(sent).toEqual([
      { path: "confirm", body: { comment: null, signOffs: [] } },
      { path: "reject", body: { comment: "Section 14(6) is missing its last sentence." } },
    ]));
  });

  it("shows each section's verbatim check and asks the confirming reviewer to sign off what it couldn't confirm", async () => {
    // the real pending batch, as if its document were a 3-page PDF and 14(6) differed from page 2
    const pdf = { ...pending.document!, contentType: "application/pdf", pageCount: 3 };
    const note = "The first 40 characters match page 2; then the item says \"21 days\" where the document says \"30 days\".";
    const variant: Batch = { ...pending, document: pdf, items: pending.items.map((item, index) => index === 1
      ? { ...item, page: 2, verbatim: { status: "not_found", pageTo: null, ocr: false, note, signOff: null } }
      : { ...item, page: 1, verbatim: { ...item.verbatim!, status: "found", pageTo: 1 } }) };
    backend.user = REVIEWER_B;
    const sent: unknown[] = [];
    server.use(
      http.get("/api/imports/:id", () => HttpResponse.json(variant)),
      http.post("/api/imports/:id/confirm", async ({ request }) => {
        sent.push(await request.json());
        return HttpResponse.json(confirmed);
      }),
    );
    renderApp(`/imports/${pending.id}`);
    const user = userEvent.setup();

    const table = await screen.findByRole("table", { name: "Sections in this import" });
    expect(within(table).getByText("found on page 1")).toBeInTheDocument();
    expect(within(table).getByText("not found")).toBeInTheDocument();
    expect(within(table).getByText(note)).toBeInTheDocument();
    expect(within(table).getByRole("link", { name: "Page 2 as printed" }))
      .toHaveAttribute("href", `/api/documents/${pdf.id}/pages/2/image`);
    expect(screen.getByText(/text extracted \(3 pages\): every section is checked against it/)).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Confirm" }));
    const dialog = await screen.findByRole("dialog", { name: "Confirm import" });
    const confirm = within(dialog).getByRole("button", { name: "Confirm import" });
    expect(confirm).toBeDisabled();
    await fill(user, within(dialog).getByLabelText(/^Regulation 14\(6\): not found/), "Page 2 as printed says 21 days.");
    expect(confirm).toBeEnabled();
    await user.click(confirm);
    await waitFor(() => expect(sent).toEqual([{ comment: null,
      signOffs: [{ itemId: pending.items[1]!.id, reason: "Page 2 as printed says 21 days." }] }]));
  });

  it("after confirmation each section links to the requirement it created", async () => {
    server.use(http.get("/api/imports/:id", () => HttpResponse.json(confirmed)));
    renderApp(`/imports/${confirmed.id}`);
    const table = await screen.findByRole("table", { name: "Sections in this import" });
    for (const item of confirmed.items) {
      expect(within(table).getByRole("link", { name: item.section! }))
        .toHaveAttribute("href", `/requirements/${item.createdRequirementId}`);
    }
  });
});

describe("a new import", () => {
  it("uploads the document, then sends the batch exactly as entered", async () => {
    let uploadType: string | null = null;
    let uploadQuery: URLSearchParams | null = null;
    let created: unknown = null;
    server.use(
      http.post("/api/documents", async ({ request }) => {
        uploadQuery = new URL(request.url).searchParams;
        // the body is not read here: in jsdom, reading a multipart body with a jsdom File never finishes; the real
        // upload is covered end to end (e2e/demo-story.e2e.ts uploads the demo document through the browser)
        uploadType = request.headers.get("content-type");
        return HttpResponse.json(uploaded, { status: 201 });
      }),
      http.post("/api/imports", async ({ request }) => {
        created = await request.json();
        return HttpResponse.json(pending, { status: 201 });
      }),
    );
    renderApp("/imports/new");
    const user = userEvent.setup();
    const file = new File(["[FICTITIOUS] amendment"], "amendment.txt", { type: "text/plain" });
    await user.upload(await fileInput(), file);
    await fill(user, screen.getByLabelText("Source URL"), "https://regulator.example.invalid/amendment.txt");
    await user.type(screen.getByLabelText("Retrieved on"), "2026-10-20");
    await user.click(screen.getByRole("button", { name: "Upload" }));
    expect(await screen.findByText(/^Stored:/)).toBeInTheDocument();
    expect(uploadType).toMatch(/^multipart\/form-data; boundary=/);
    expect((uploadQuery as URLSearchParams | null)?.get("retrievedAt")).toBe("2026-10-19T18:30:00.000Z");

    const regulation = regulationsJson.items.find((r) => r.citation === "SYN-IRA/REG/2025/03")!;
    await user.click(screen.getByRole("combobox", { name: "Regulation it amends" }));
    await user.click(await screen.findByRole("option", { name: `${regulation.citation} - ${regulation.title}` }));
    await fill(user, screen.getByLabelText("Section 1"), "Regulation 14(6)");
    await fill(user, screen.getByLabelText("Verbatim text 1"), "  The insurer shall inform the claimant.");
    await fill(user, screen.getByLabelText("Retire sections"), "Regulation 9(1)");
    await user.click(screen.getByRole("button", { name: "Create import" }));
    await waitFor(() => expect(created).toEqual({
      documentId: uploaded.id, regulationId: regulation.id, newRegulation: null,
      items: [{ section: "Regulation 14(6)", verbatimText: "  The insurer shall inform the claimant.", page: null, new: null,
        matchRequirementId: null, correctedFromOcr: null, makerNote: null, context: [] }],
      retireSections: ["Regulation 9(1)"],
    }));
    expect(await screen.findByRole("table", { name: "Sections in this import" })).toBeInTheDocument();
    // a born-digital document: nothing to correct from OCR, so no such box
    expect(screen.queryByLabelText("Corrected from OCR")).not.toBeInTheDocument();
  });

  it("on a document with OCR pages, a section can be marked as corrected from OCR", async () => {
    let created: { items: { correctedFromOcr: boolean | null }[] } | null = null;
    server.use(
      // the real upload's answer, as if the document had two scanned pages with an OCR layer
      http.post("/api/documents", () => HttpResponse.json({ ...uploaded, textLayerPages: 0, ocrPages: 2, pageCount: 2,
        contentType: "application/pdf" }, { status: 201 })),
      http.post("/api/imports", async ({ request }) => {
        created = await request.json() as typeof created;
        return HttpResponse.json(pending, { status: 201 });
      }),
    );
    renderApp("/imports/new");
    const user = userEvent.setup();
    await user.upload(await fileInput(), new File(["%PDF"], "scan.pdf", { type: "application/pdf" }));
    await fill(user, screen.getByLabelText("Source URL"), "https://regulator.example.invalid/scan.pdf");
    await user.click(screen.getByRole("button", { name: "Upload" }));
    expect(await screen.findByText(/text extracted \(2 pages\)/)).toBeInTheDocument();

    const regulation = regulationsJson.items.find((r) => r.citation === "SYN-IRA/REG/2025/03")!;
    await user.click(screen.getByRole("combobox", { name: "Regulation it amends" }));
    await user.click(await screen.findByRole("option", { name: `${regulation.citation} - ${regulation.title}` }));
    await fill(user, screen.getByLabelText("Section 1"), "Para 3");
    await fill(user, screen.getByLabelText("Verbatim text 1"), "CHAPTER III");
    await user.click(screen.getByLabelText("Corrected from OCR"));
    await user.click(screen.getByRole("button", { name: "Create import" }));
    await waitFor(() => expect(created?.items[0]?.correctedFromOcr).toBe(true));
  });

  it("the same bytes again: explained, and the stored document can be used instead", async () => {
    server.use(http.post("/api/documents", () => problem(409, "document-already-exists", "Document already exists",
      "These bytes were uploaded before.", { existingDocumentId: uploaded.id, batches: [] })));
    renderApp("/imports/new");
    const user = userEvent.setup();
    await user.upload(await fileInput(), new File(["x"], "again.txt", { type: "text/plain" }));
    await user.click(screen.getByRole("button", { name: "Upload" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Use the stored document instead of a new upload");
    await user.click(screen.getByRole("button", { name: "Use the stored document" }));
    expect(await screen.findByText(/^Stored:/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Download" })).toHaveAttribute("href", `/api/documents/${uploaded.id}/content`);
  });
});
