import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it } from "vitest";
import { totalsByModelVersion, type RunSummary } from "../ai/byModel";
import type { components } from "../api/schema";
import { buildMatrix } from "../coverage/matrix";
import coverageCellsJson from "../test/fixtures/coverage-cells.json";
import coverageSummaryJson from "../test/fixtures/coverage-summary.json";
import impactsJson from "../test/fixtures/impacts.json";
import runsJson from "../test/fixtures/suggestion-runs.json";
import { plain } from "../test/mappings";
import { fill } from "../test/fill";
import { renderApp } from "../test/render";
import { backend, problem, resetBackend, REVIEWER, server } from "../test/server";

type Cell = components["schemas"]["CoverageCell"];
const cells = coverageCellsJson.items as unknown as Cell[];
const impacts = impactsJson.items as unknown as components["schemas"]["ImpactItem"][];
const runs = runsJson.items as unknown as RunSummary[];

beforeEach(() => {
  resetBackend();
  backend.user = REVIEWER;
});

describe("dashboard", () => {
  it("shows review, coverage, impacts and the AI's counts per model version, from the real summaries", async () => {
    renderApp("/");
    expect(await screen.findByRole("heading", { name: "Welcome, Synthetic Reviewer A" })).toBeInTheDocument();
    const c = coverageSummaryJson.cells;
    expect(await screen.findByText(`${c.covered} covered`)).toBeInTheDocument();
    expect(screen.getByText(`${c.uncovered} uncovered`)).toBeInTheDocument();
    const table = await screen.findByRole("table", { name: "AI suggestions per model version" });
    const run = runs[0]!;
    const row = within(table).getByText(`${run.model} ${run.modelVersion}`).closest("tr")!;
    const decided = run.decided!.approved + run.decided!.rejected;
    expect(within(row).getAllByRole("cell").map((cell) => cell.textContent)).toEqual([
      // seed runs are synthetic, and say so
      `${run.model} ${run.modelVersion}${run.synthetic ? "synthetic" : ""}`, String(run.decided!.pending),
      String(run.decided!.approved), String(run.decided!.rejected),
      // a share always shows its counts: "90% (9 of 10)"
      `${Math.round((run.decided!.approved / decided) * 100)}% (${run.decided!.approved} of ${decided})`,
    ]);
    expect(run.synthetic).toBe(true);
    expect(screen.getByRole("link", { name: "How we know the learning helps" })).toHaveAttribute("href", "/ai-evidence");
    // right after a reset nothing is timed yet: no median that looks meaningful
    expect(await screen.findByTestId("median-review-time")).toHaveTextContent("Not enough timed decisions yet (n = 0)");
  });
});

describe("totals per model version", () => {
  it("adds up runs of the same version, newest version first, and leaves the rate open while nothing is decided", () => {
    const run = (version: string, createdAt: string, approved: number, rejected: number, pending: number): RunSummary =>
      ({ ...runs[0]!, modelVersion: version, createdAt, decided: { approved, rejected, pending },
        counts: { submitted: 10, created: approved + rejected + pending, skipped: 0 } });
    expect(totalsByModelVersion([run("0.1", "2026-01-01T00:00:00Z", 3, 1, 2), run("0.2", "2026-02-01T00:00:00Z", 0, 0, 5),
      run("0.1", "2026-01-05T00:00:00Z", 1, 1, 0)]).map((t) => [t.version, t.runs, t.approved, t.rejected, t.pending, t.approvalRate]))
      .toEqual([["0.2", 1, 0, 0, 5, null], ["0.1", 2, 4, 2, 2, 4 / 6]]);
  });

  it("marks a version synthetic only when every run of it was on synthetic data", () => {
    const run = (version: string, synthetic: boolean): RunSummary => ({ ...runs[0]!, modelVersion: version, synthetic });
    expect(totalsByModelVersion([run("a", true), run("a", true), run("b", true), run("b", false), run("c", false)])
      .map((t) => [t.version, t.synthetic]).sort())
      .toEqual([["a", true], ["b", false], ["c", false]]);
  });
});

describe("coverage matrix", () => {
  it("builds requirement x product from the real cells, sections in natural order", () => {
    const matrix = buildMatrix(cells);
    expect(matrix.products).toEqual(["SYN-CGL", "SYN-CVP", "SYN-ECP"]);
    expect(matrix.rows.length * matrix.products.length).toBe(cells.length);
    const sections = matrix.rows.filter((r) => r.regulationCitation === "SYN-IRA/REG/2025/03").map((r) => r.section);
    expect(sections.indexOf("Regulation 6(1)")).toBeLessThan(sections.indexOf("Regulation 11(3)"));
  });

  it("colour-codes every cell, shows not applicable, and opens a cell's details", async () => {
    renderApp("/coverage");
    const matrix = await screen.findByRole("table", { name: "Coverage matrix" });
    const notApplicable = cells.find((cell) => cell.status === "not_applicable")!;
    const button = within(matrix).getByRole("button", {
      name: `${notApplicable.section}, ${notApplicable.productCode}: Not applicable`,
    });
    const uncovered = cells.find((cell) => cell.status === "uncovered")!;
    expect(within(matrix).getAllByRole("button", { name: `${uncovered.section}, ${uncovered.productCode}: Uncovered` }))
      .not.toHaveLength(0);
    await userEvent.setup().click(button);
    const dialog = await screen.findByRole("dialog");
    // the reason in the cell's summary, and again in the pair's decision records (applicability panel)
    expect(await within(dialog).findAllByText(notApplicable.applicabilityDecision!.reason!)).toHaveLength(2);
    expect(within(dialog).getByText(/If it applied, it would be: Uncovered/)).toBeInTheDocument();
  });

  it("warns when a not-applicable cell has approved mappings", async () => {
    const contradiction = { ...cells.find((cell) => cell.status === "not_applicable")!, hasApprovedMappings: true };
    server.use(http.get("/api/coverage", () => HttpResponse.json({ ...coverageCellsJson, items: [contradiction] })));
    renderApp("/coverage");
    const matrix = await screen.findByRole("table", { name: "Coverage matrix" });
    expect(within(matrix).getByRole("button", { name: /but approved mappings exist$/ })).toBeInTheDocument();
  });
});

describe("change impacts", () => {
  const superseded = impacts.find((item) => item.type === "requirement_superseded" && item.wording)!;
  const carriable = impacts.find((item) => item.carryForward && item.source?.kind === "mapping")!;

  it("shows urgency, the decision on the old version and the word diff", async () => {
    renderApp("/impacts");
    await screen.findAllByText("Decided on the old version:"); // the cards have arrived
    const deleted = superseded.wording!.diff.find((part) => part.op === "delete")!;
    const inserted = superseded.wording!.diff.find((part) => part.op === "insert")!;
    expect(screen.getAllByText(deleted.text!, { selector: "del" })).not.toHaveLength(0);
    expect(screen.getAllByText(inserted.text!, { selector: "ins" })).not.toHaveLength(0);
  });

  it("carries a mapping forward with a note, and shows the new pending mapping", async () => {
    const sent: unknown[] = [];
    server.use(http.post(`/api/mappings/${carriable.source!.id}/carry-forward`, async ({ request }) => {
      sent.push(await request.json());
      return HttpResponse.json({ ...plain, id: "9f9f9f9f-0000-4000-8000-00000000009f", origin: "carried_forward" }, { status: 201 });
    }));
    renderApp("/impacts");
    const user = userEvent.setup();
    const buttons = await screen.findAllByRole("button", { name: "Carry forward" });
    expect(buttons).toHaveLength(impacts.filter((item) => item.carryForward && item.state === "open").length);
    const card = (await screen.findAllByText(new RegExp(`with ${carriable.target!.artifact!.code} v${carriable.target!.artifact!.version}`)))[0]!
      .closest(".mantine-Card-root")! as HTMLElement;
    await user.click(within(card).getByRole("button", { name: "Carry forward" }));
    const dialog = await screen.findByRole("dialog");
    await fill(user, within(dialog).getByLabelText(/Note/), "Still covered by the new version.");
    await user.click(within(dialog).getByRole("button", { name: "Carry forward" }));
    expect(await within(dialog).findByRole("link", { name: "the new pending mapping" }))
      .toHaveAttribute("href", "/mappings/9f9f9f9f-0000-4000-8000-00000000009f");
    expect(sent).toEqual([{ note: "Still covered by the new version." }]);
  });

  it("explains a carry forward the server refuses (the new pair already has a mapping)", async () => {
    server.use(http.post(`/api/mappings/${carriable.source!.id}/carry-forward`, () =>
      problem(409, "mapping-already-exists", "Mapping already exists",
        "The pair already has a mapping (pending AI suggestion); decide that one instead.")));
    renderApp("/impacts");
    const user = userEvent.setup();
    await user.click((await screen.findAllByRole("button", { name: "Carry forward" }))[0]!);
    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Carry forward" }));
    expect(await within(dialog).findByRole("alert")).toHaveTextContent("already has a mapping");
  });

  it("offers no carry forward to a viewer", async () => {
    backend.user = { ...REVIEWER, role: "viewer" };
    renderApp("/impacts");
    await screen.findAllByText("Decided on the old version:"); // the cards have arrived
    expect(screen.queryByRole("button", { name: "Carry forward" })).not.toBeInTheDocument();
  });

  it("filters by state and urgency through the address", async () => {
    const queries: URLSearchParams[] = [];
    server.use(http.get("/api/impacts", ({ request }) => {
      queries.push(new URL(request.url).searchParams);
      return HttpResponse.json(impactsJson);
    }));
    renderApp("/impacts?state=resolved&urgency=due_soon");
    await waitFor(() => expect(queries.at(-1)?.get("state")).toBe("resolved"));
    expect(queries.at(-1)?.get("urgency")).toBe("due_soon");
  });
});

describe("AI learning evidence", () => {
  it("shows the committed simulation report, marked as synthetic", async () => {
    renderApp("/ai-evidence");
    expect(await screen.findByRole("heading", { name: "AI learning evidence" })).toBeInTheDocument();
    expect(screen.getByText("Synthetic simulation")).toBeInTheDocument();
    expect(screen.getByText(/SYNTHETIC SIMULATION - templated text with known answers/)).toBeInTheDocument();
    expect(screen.getAllByRole("heading", { level: 3 }).map((h) => h.textContent)
      .filter((text) => text !== "RegBridge")).toEqual([
      "1. Easy world, first design (before the fix)",
      "2. Hard world, first design (before the fix)",
      "3. Hard world, fixed design (A audit sample + B prior-anchored training)",
      "4. Hard world, fixed design + conflict rule on cold-start relevance",
      "5. Gold evaluation: every model version ranked against the known answers",
    ]);
    expect(screen.getAllByText("Every round")).toHaveLength(4);
    // every column of the gold section's tables has its definition (a header without one is marked missing)
    for (const header of ["P@1", "P@3", "R@5", "approved, shown, confidence >= 0.8", "correct below threshold (missed)",
      "decision"]) {
      expect(document.querySelector(`[data-guide-entry="${header}"]`)).not.toBeNull();
    }
    expect(document.querySelector("[data-guide-missing]")).toBeNull();
  });
});
