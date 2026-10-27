import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it } from "vitest";
import { fill } from "../test/fill";
import { renderApp } from "../test/render";
import { backend, problem, resetBackend, REVIEWER, server } from "../test/server";
import {
  approvedPage, auditItem, conflict, ownMapping, page, pendingPage, plain, type MappingItem,
} from "../test/mappings";

/** A fake queue answering with real responses; records every list query and decision. */
let queries: URLSearchParams[];
let decisions: { path: string; body: unknown }[];

function serveQueue(views: { audit?: MappingItem[]; pending?: MappingItem[]; approved?: MappingItem[] } = {}) {
  const pending = views.pending ?? pendingPage.items;
  server.use(
    http.get("/api/mappings", ({ request }) => {
      const query = new URL(request.url).searchParams;
      queries.push(query);
      const items = query.get("flag") === "audit" ? (views.audit ?? [])
        : query.get("status") === "pending" ? pending
        : query.get("status") === "approved" ? (views.approved ?? approvedPage.items) : [];
      return HttpResponse.json(page(query.get("size") === "1" ? items.slice(0, 1) : items, items.length));
    }),
    http.post("/api/mappings/:id/:decision", async ({ request, params }) => {
      decisions.push({ path: `${params.id}/${params.decision}`, body: await request.json() });
      return HttpResponse.json({ ...plain, status: params.decision === "approve" ? "approved" : "rejected" });
    }),
  );
}

/** The table row of a mapping (its requirement link points to the mapping). */
const rowOf = (id: string) => document.querySelector(`a[href="/mappings/${id}"]`)!.closest("tr")!;
/** A tab by the start of its name (the name also contains the count). */
const tab = (name: string) =>
  screen.getAllByRole("tab").find((element) => (element.textContent ?? "").startsWith(name))!;

describe("the review queue", () => {
  beforeEach(() => {
    resetBackend();
    backend.user = REVIEWER;
    queries = [];
    decisions = [];
  });

  it("opens on All pending when the audit sample is empty, and every tab shows its count", async () => {
    serveQueue({ audit: [] });
    renderApp("/queue");
    await screen.findByRole("table", { name: "Mappings" });
    expect(tab("All pending")).toHaveAttribute("aria-selected", "true");
    expect(screen.queryByText(/Decide these first/)).not.toBeInTheDocument();
    expect(screen.getByLabelText("0 audit sample")).toBeInTheDocument();
    expect(screen.getByLabelText(`${pendingPage.totalItems} all pending`)).toBeInTheDocument();
    expect(screen.getByLabelText(`${approvedPage.totalItems} approved`)).toBeInTheDocument();
    expect(screen.getByLabelText("0 rejected")).toBeInTheDocument();
    // the real conflict pair shows its flag
    expect(within(rowOf(conflict.id)).getByLabelText(/^Conflict: number_mismatch: 15 days vs 14 days/))
      .toBeInTheDocument();
  });

  it("opens on the audit sample when it has items", async () => {
    serveQueue({ audit: [auditItem()] });
    renderApp("/queue");
    expect(await screen.findByText(/Decide these first/)).toBeInTheDocument();
    expect(tab("Audit sample")).toHaveAttribute("aria-selected", "true");
    const row = rowOf(conflict.id);
    expect(within(row).getByLabelText(/^Audit sample: audit/)).toBeInTheDocument();
    expect(within(row).getByText(`${Math.round(conflict.confidence! * 100)}%`)).toBeInTheDocument();
    const list = queries.find((q) => q.get("flag") === "audit" && q.get("size") === "20")!;
    expect(list.get("status")).toBe("pending");
    expect(list.get("sort")).toBe("createdAt,asc");
  });

  it("an explicit view in the address wins", async () => {
    serveQueue({ audit: [auditItem()] });
    renderApp("/queue?view=approved");
    await screen.findByRole("table", { name: "Mappings" });
    expect(tab("Approved")).toHaveAttribute("aria-selected", "true");
    const first = approvedPage.items[0]!;
    expect(within(rowOf(first.id)).getByText(first.reviewerName!)).toBeInTheDocument();
  });

  it("sorts the pending queue by uncertainty", async () => {
    serveQueue();
    renderApp("/queue?view=pending");
    const user = userEvent.setup();
    await screen.findByRole("table", { name: "Mappings" });
    await user.click(screen.getByRole("combobox", { name: "Sort" }));
    await user.click(await screen.findByRole("option", { name: "Most uncertain first" }));
    await waitFor(() => expect(queries.at(-1)?.get("sort")).toBe("uncertainty,desc"));
  });

  it("approves with an optional comment", async () => {
    serveQueue();
    renderApp("/queue?view=pending");
    const user = userEvent.setup();
    await screen.findByRole("table", { name: "Mappings" });
    await user.click(within(rowOf(plain.id)).getByRole("button", { name: "Approve" }));
    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Approve" }));
    await waitFor(() => expect(decisions).toEqual([{ path: `${plain.id}/approve`, body: { comment: null, reviewSeconds: null } }])); // from the queue list: not timed
    expect(await screen.findByText(`${plain.requirement!.section} - ${plain.artifact!.code} v${plain.artifact!.version}`))
      .toBeInTheDocument(); // the notification
  });

  it("requires a reason to reject", async () => {
    serveQueue();
    renderApp("/queue?view=pending");
    const user = userEvent.setup();
    await screen.findByRole("table", { name: "Mappings" });
    await user.click(within(rowOf(conflict.id)).getByRole("button", { name: "Reject" }));
    const dialog = await screen.findByRole("dialog");
    const reject = within(dialog).getByRole("button", { name: "Reject" });
    expect(reject).toBeDisabled();
    await fill(user, within(dialog).getByLabelText(/Reason/), "  Conflicts: 15 days where 14 are required.  ");
    await user.click(reject);
    await waitFor(() =>
      expect(decisions).toEqual([
        { path: `${conflict.id}/reject`, body: { comment: "Conflicts: 15 days where 14 are required.", reviewSeconds: null } },
      ]),
    );
  });

  it("explains when another reviewer decided first", async () => {
    serveQueue();
    server.use(
      http.post("/api/mappings/:id/approve", () =>
        problem(409, "mapping-already-decided", "Mapping already decided",
          "Mapping was already rejected by Synthetic Reviewer B at 2026-10-19T05:00:00Z."),
      ),
    );
    renderApp("/queue?view=pending");
    const user = userEvent.setup();
    await screen.findByRole("table", { name: "Mappings" });
    await user.click(within(rowOf(plain.id)).getByRole("button", { name: "Approve" }));
    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Approve" }));
    expect(await within(dialog).findByRole("alert")).toHaveTextContent("already rejected by Synthetic Reviewer B");
    expect(within(dialog).getByRole("button", { name: "Close and reload" })).toBeInTheDocument();
  });

  it("disables approve and reject on the reviewer's own mapping, with the reason", async () => {
    const own = ownMapping();
    serveQueue({ pending: [own] });
    renderApp("/queue?view=pending");
    await screen.findByRole("table", { name: "Mappings" });
    const row = rowOf(own.id);
    const approve = within(row).getByRole("button", { name: "Approve" });
    expect(approve).toHaveAttribute("aria-disabled", "true");
    expect(within(row).getByRole("button", { name: "Reject" })).toHaveAttribute("aria-disabled", "true");
    expect(approve).toHaveAccessibleDescription(/another reviewer must decide it/);
    expect(within(row).getByText("Created by you")).toBeInTheDocument();
    await userEvent.setup().click(approve); // ignored: no dialog
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("offers no decisions to a viewer", async () => {
    backend.user = { ...REVIEWER, role: "viewer" };
    serveQueue();
    renderApp("/queue?view=pending");
    await screen.findByRole("table", { name: "Mappings" });
    expect(screen.queryByRole("button", { name: "Approve" })).not.toBeInTheDocument();
  });

  it("shows the server's problem when the list fails", async () => {
    server.use(http.get("/api/mappings", () => problem(400, "invalid-input", "Invalid input", "Sort 'x' is not allowed.")));
    renderApp("/queue?view=pending");
    expect(await screen.findAllByText("Sort 'x' is not allowed.")).not.toHaveLength(0);
  });
});
