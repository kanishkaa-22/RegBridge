import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it } from "vitest";
import { pairState, reviewBlocked } from "../applicability/ApplicabilityPanel";
import {
  confirmed, confirmedHere, confirmedWithWithdrawal, decisionsPage, pageOf, pendingByMe, pendingByOther, requirement,
  withdrawal,
} from "../test/applicability";
import coverageCellsJson from "../test/fixtures/coverage-cells.json";
import requirementsJson from "../test/fixtures/requirements.json";
import { fill } from "../test/fill";
import { renderApp } from "../test/render";
import { backend, resetBackend, REVIEWER, server } from "../test/server";

beforeEach(() => {
  resetBackend();
  backend.user = REVIEWER;
});

/** Serves these decision records for every applicability list request, and collects the writes. */
function serveDecisions(items: Parameters<typeof pageOf>[0]) {
  const writes: { path: string; body: unknown }[] = [];
  server.use(
    http.get("/api/applicability", () => HttpResponse.json(pageOf(items))),
    http.post("/api/applicability", async ({ request }) => {
      writes.push({ path: "propose", body: await request.json() });
      return HttpResponse.json(pendingByOther, { status: 201 });
    }),
    http.post("/api/applicability/:id/:action", async ({ params, request }) => {
      writes.push({ path: `${String(params.id)}/${String(params.action)}`, body: await request.json() });
      return HttpResponse.json(pendingByOther);
    }),
  );
  return writes;
}

const productRow = (code: string) =>
  within(screen.getByRole("table", { name: "Applicability" })).getByText(code).closest("tr")!;

describe("what applies to a pair", () => {
  const product = confirmed.product!.id;

  it("a confirmed, not withdrawn decision wins; else a pending proposal; else it applies", () => {
    expect(pairState([confirmedHere], product).state).toBe("not_applicable");
    expect(pairState([pendingByOther], product).state).toBe("proposed");
    expect(pairState([], product).state).toBe("applies");
    expect(pairState([{ ...pendingByOther, status: "rejected" }], product).state).toBe("applies");
    // a confirmed withdrawal makes the decision inactive (the server says active = false)
    expect(pairState([{ ...confirmedHere, active: false }], product).state).toBe("applies");
    const withPending = pairState([confirmedWithWithdrawal, withdrawal], product);
    expect(withPending.state).toBe("not_applicable");
    expect(withPending.withdrawal?.id).toBe(withdrawal.id);
  });

  it("nobody decides their own proposal (maker-checker)", () => {
    expect(reviewBlocked(pendingByMe, REVIEWER)).toMatch(/another reviewer must confirm or reject it/);
    expect(reviewBlocked(pendingByOther, REVIEWER)).toBeNull();
  });
});

describe("requirements", () => {
  it("lists the current requirements and searches their text in the address", async () => {
    const asked: URLSearchParams[] = [];
    server.use(http.get("/api/requirements", ({ request }) => {
      asked.push(new URL(request.url).searchParams);
      return HttpResponse.json(requirementsJson);
    }));
    renderApp("/requirements");
    const table = await screen.findByRole("table", { name: "Requirements" });
    expect(within(table).getAllByRole("row")).toHaveLength(requirementsJson.items.length + 1);
    expect(asked[0]!.get("current")).toBe("true");
    const user = userEvent.setup();
    await fill(user, screen.getByLabelText("Search the verbatim text"), "grievance");
    await user.click(screen.getByRole("button", { name: "Search" }));
    await waitFor(() => expect(asked.some((query) => query.get("q") === "grievance")).toBe(true));
    expect(asked.find((query) => query.get("q") === "grievance")!.getAll("sort")).toEqual(["rank,desc"]);
    await user.click(screen.getByLabelText("Include superseded wording"));
    await waitFor(() => expect(asked.some((query) => query.get("current") === "false")).toBe(true));
  });
});

describe("one requirement", () => {
  it("shows the verbatim text and every wording, the later one as a word diff", async () => {
    serveDecisions([]);
    renderApp(`/requirements/${requirement.id}`);
    expect(await screen.findByRole("heading", { name: requirement.section! })).toBeInTheDocument();
    const [first, second] = requirement.versions;
    expect(screen.getByText("First wording", { exact: false })).toBeInTheDocument();
    expect(screen.getAllByText(first!.verbatimText!).length).toBeGreaterThan(0);
    const removed = second!.changesFromPrevious.filter((part) => part.op === "delete").map((part) => part.text);
    const added = second!.changesFromPrevious.filter((part) => part.op === "insert").map((part) => part.text);
    expect(removed.length).toBeGreaterThan(0);
    for (const text of removed) {
      expect(screen.getByText(text!.trim(), { selector: "del" })).toBeInTheDocument();
    }
    for (const text of added) {
      expect(screen.getByText(text!.trim(), { selector: "ins" })).toBeInTheDocument();
    }
    const mappings = screen.getByRole("table", { name: "Mappings to this wording" });
    expect(within(mappings).getAllByRole("row")).toHaveLength(requirement.mappings.length + 1);
  });

  it("a list item's context is shown above its text, labelled, and never as part of it", async () => {
    // the real requirement, as if it were a list item with the words printed around it
    const context = [
      { kind: "heading" as const, label: "Para 3", text: "Prospectus" },
      { kind: "refers_to" as const, label: "Para 3", text: "refer Regulation 9 (c) of the Regulations" },
      { kind: "lead_in" as const, label: "Para 3", text: "Minimum Information to be given to customers at the time of sale:" },
    ];
    serveDecisions([]);
    server.use(
      http.get("/api/requirements/:id", () => HttpResponse.json({ ...requirement, context })),
      http.get("/api/requirements", () => HttpResponse.json({ ...requirementsJson,
        items: requirementsJson.items.map((row, index) => (index === 0 ? { ...row, context } : row)) })),
    );
    renderApp(`/requirements/${requirement.id}`);

    expect(await screen.findByText("Context (not part of the requirement's text)")).toBeInTheDocument();
    expect(screen.getByText("Para 3 heading:")).toBeInTheDocument();
    expect(screen.getByText("Para 3 refers to:")).toBeInTheDocument();
    expect(screen.getByText("Para 3 lead-in:")).toBeInTheDocument();
    expect(screen.getByText("Minimum Information to be given to customers at the time of sale:", { exact: false }))
      .toBeInTheDocument();
    expect(screen.getAllByText(requirement.verbatimText!).length).toBeGreaterThan(0);

    renderApp("/requirements");
    const table = await screen.findByRole("table", { name: "Requirements" });
    expect(within(table).getByText(/Prospectus \/ refer Regulation 9 \(c\) of the Regulations \/ Minimum Information/))
      .toBeInTheDocument();
  });

  it("every product applies until decided; a reviewer proposes not applicable with a reason", async () => {
    const writes = serveDecisions([]);
    renderApp(`/requirements/${requirement.id}`);
    const row = await waitFor(() => productRow(confirmed.product!.code!));
    expect(within(row).getByText("applies (assumed)")).toBeInTheDocument();
    const user = userEvent.setup();
    await user.click(within(row).getByRole("button", { name: "Propose not applicable" }));
    const dialog = await screen.findByRole("dialog", { name: "Propose: not applicable" });
    expect(within(dialog).getByRole("button", { name: "Propose" })).toBeDisabled();
    await fill(user, within(dialog).getByLabelText(/^Reason/), "  Covered by a separate scheme.  ");
    await user.click(within(dialog).getByRole("button", { name: "Propose" }));
    await waitFor(() => expect(writes).toEqual([{ path: "propose", body: {
      requirementId: requirement.id, productId: confirmed.product!.id, reason: "Covered by a separate scheme.",
    } }]));
  });

  it("a second reviewer confirms someone else's proposal; their own is not allowed, with the reason", async () => {
    const writes = serveDecisions([pendingByOther]);
    renderApp(`/requirements/${requirement.id}`);
    const row = await waitFor(() => productRow(confirmed.product!.code!));
    expect(within(row).getByText("proposal pending")).toBeInTheDocument();
    const user = userEvent.setup();
    await user.click(within(row).getByRole("button", { name: "Confirm" }));
    const dialog = await screen.findByRole("dialog", { name: "Confirm not applicable" });
    await user.click(within(dialog).getByRole("button", { name: "Confirm" }));
    await waitFor(() => expect(writes).toEqual([{ path: `${pendingByOther.id}/confirm`, body: { comment: null } }]));
  });

  it("the proposer's own proposal: confirm and reject are not allowed, and say why", async () => {
    serveDecisions([pendingByMe]);
    renderApp(`/requirements/${requirement.id}`);
    const row = await waitFor(() => productRow(confirmed.product!.code!));
    const confirm = within(row).getByRole("button", { name: "Confirm" });
    expect(confirm).toHaveAttribute("aria-disabled", "true");
    expect(confirm).toHaveAccessibleDescription(/another reviewer must confirm or reject it/);
    expect(within(row).getByRole("button", { name: "Reject" })).toHaveAttribute("aria-disabled", "true");
  });

  it("a rejection needs a reason", async () => {
    const writes = serveDecisions([pendingByOther]);
    renderApp(`/requirements/${requirement.id}`);
    const user = userEvent.setup();
    await user.click(within(await waitFor(() => productRow(confirmed.product!.code!))).getByRole("button", { name: "Reject" }));
    const dialog = await screen.findByRole("dialog", { name: "Reject not applicable" });
    expect(within(dialog).getByRole("button", { name: "Reject" })).toBeDisabled();
    await fill(user, within(dialog).getByLabelText(/^Reason/), "It does apply: the product sells to retail customers.");
    await user.click(within(dialog).getByRole("button", { name: "Reject" }));
    await waitFor(() => expect(writes[0]).toEqual({ path: `${pendingByOther.id}/reject`,
      body: { comment: "It does apply: the product sells to retail customers." } }));
  });

  it("a confirmed decision can be withdrawn (a new record, confirmed by a second reviewer)", async () => {
    const writes = serveDecisions([confirmedHere]);
    renderApp(`/requirements/${requirement.id}`);
    const row = await waitFor(() => productRow(confirmed.product!.code!));
    expect(within(row).getByText("not applicable")).toBeInTheDocument();
    expect(within(row).getByText(`"${confirmed.reason}"`)).toBeInTheDocument();
    const user = userEvent.setup();
    await user.click(within(row).getByRole("button", { name: "Withdraw" }));
    const dialog = await screen.findByRole("dialog", { name: "Propose withdrawal" });
    expect(dialog).toHaveTextContent("keeps counting until a different reviewer confirms the withdrawal");
    await fill(user, within(dialog).getByLabelText(/^Reason/), "The product now covers this case.");
    await user.click(within(dialog).getByRole("button", { name: "Propose withdrawal" }));
    await waitFor(() => expect(writes).toEqual([{ path: `${confirmedHere.id}/withdraw`,
      body: { reason: "The product now covers this case." } }]));
  });

  it("a pending withdrawal is shown and decided like a proposal; every record has its history", async () => {
    serveDecisions([confirmedWithWithdrawal, withdrawal]);
    renderApp(`/requirements/${requirement.id}?decision=${withdrawal.id}`);
    const row = await waitFor(() => productRow(confirmed.product!.code!));
    expect(within(row).getByText("withdrawal pending")).toBeInTheDocument();
    expect(within(row).getByRole("button", { name: "Confirm withdrawal" })).toBeInTheDocument();
    expect(within(row).queryByRole("button", { name: "Withdraw" })).toBeNull();
    const records = screen.getByRole("table", { name: "Decision records" });
    expect(records.querySelector(`#decision-${withdrawal.id}`)).toHaveAttribute("data-highlighted", "true");
    await userEvent.setup().click(within(records).getAllByRole("button", { name: "History" })[0]!);
    expect(await screen.findByRole("dialog", { name: /^History: not applicable/ })).toBeInTheDocument();
  });

  it("a superseded wording gets no new proposal, with the reason", async () => {
    serveDecisions([]);
    server.use(http.get("/api/requirements/:id", () => HttpResponse.json({ ...requirement, current: false })));
    renderApp(`/requirements/${requirement.id}`);
    const row = await waitFor(() => productRow(confirmed.product!.code!));
    expect(within(row).getByRole("button", { name: "Propose not applicable" })).toHaveAccessibleDescription(
      /decide applicability on the current wording/);
  });
});

describe("the review queue's pending applicability proposals", () => {
  it("lists them with a count, links each to its requirement, and keeps maker-checker", async () => {
    serveDecisions([pendingByOther, pendingByMe]);
    server.use(http.get("/api/applicability", () => HttpResponse.json(pageOf([pendingByOther, pendingByMe]))));
    renderApp("/queue?view=applicability");
    const table = await screen.findByRole("table", { name: "Pending applicability proposals" });
    expect(screen.getByLabelText("2 pending applicability proposals")).toBeInTheDocument();
    const [other, mine] = within(table).getAllByRole("row").slice(1);
    expect(within(other!).getByRole("link", { name: pendingByOther.requirement!.section! }))
      .toHaveAttribute("href", `/requirements/${requirement.id}?decision=${pendingByOther.id}`);
    expect(within(other!).getByRole("button", { name: "Confirm" })).not.toHaveAttribute("aria-disabled");
    expect(within(mine!).getByRole("button", { name: "Confirm" })).toHaveAttribute("aria-disabled", "true");
    expect(within(mine!).getByText("Proposed by you")).toBeInTheDocument();
    expect(screen.queryByRole("combobox", { name: "Sort" })).toBeNull(); // no sort: oldest first, no filters
  });
});

describe("the coverage cell", () => {
  it("shows the pair's applicability, from the real confirmed decision", async () => {
    const cell = coverageCellsJson.items.find((c) => c.status === "not_applicable")!;
    renderApp("/coverage");
    await screen.findByRole("table", { name: "Coverage matrix" });
    const user = userEvent.setup();
    const label = `${cell.section}, ${cell.productCode}:`;
    await user.click(screen.getAllByRole("button").find((b) => b.getAttribute("aria-label")?.startsWith(label))!);
    const dialog = await screen.findByRole("dialog", { name: "Coverage cell" });
    const panel = await within(dialog).findByRole("table", { name: "Applicability" });
    expect(within(panel).getAllByRole("row")).toHaveLength(2); // only this product
    expect(within(panel).getByText("not applicable")).toBeInTheDocument();
    expect(decisionsPage.items.some((d) => d.requirement!.id === cell.requirementId && d.product!.id === cell.productId)).toBe(true);
  });
});
