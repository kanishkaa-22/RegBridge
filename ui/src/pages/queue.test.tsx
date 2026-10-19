import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it } from "vitest";
import { renderApp } from "../test/render";
import { backend, problem, resetBackend, REVIEWER, server } from "../test/server";
import { conflictMapping, mapping, ownMapping, page, PLAIN_ID, type MappingItem } from "../test/mappings";

/** A fake queue: records the query of every list request and the body of every decision. */
let queries: URLSearchParams[];
let decisions: { path: string; body: unknown }[];

function serveQueue(items: { audit?: MappingItem[]; pending?: MappingItem[] }) {
  server.use(
    http.get("/api/mappings", ({ request }) => {
      const query = new URL(request.url).searchParams;
      queries.push(query);
      if (query.get("flag") === "audit") {
        return HttpResponse.json(page(items.audit ?? []));
      }
      return HttpResponse.json(page(query.get("status") === "pending" ? (items.pending ?? []) : []));
    }),
    http.post("/api/mappings/:id/:decision", async ({ request, params }) => {
      decisions.push({ path: `${params.id}/${params.decision}`, body: await request.json() });
      return HttpResponse.json(mapping({ status: params.decision === "approve" ? "approved" : "rejected" }));
    }),
  );
}

const rowOf = (text: string) => screen.getByText(text).closest("tr")!;

describe("the review queue", () => {
  beforeEach(() => {
    resetBackend();
    backend.user = REVIEWER;
    queries = [];
    decisions = [];
  });

  it("opens on the audit sample, with counts, and shows conflict and audit flags", async () => {
    serveQueue({ audit: [conflictMapping()], pending: [conflictMapping(), mapping()] });
    renderApp("/queue");
    expect(await screen.findByText(/Decide these first/)).toBeInTheDocument();
    const row = (await screen.findByText("Regulation 11(3)")).closest("tr")!;
    expect(within(row).getByLabelText(/^Conflict: number_mismatch: 15 days vs 14 days/)).toBeInTheDocument();
    expect(within(row).getByLabelText(/^Audit sample: audit/)).toBeInTheDocument();
    expect(within(row).getByText("62%")).toBeInTheDocument();
    const list = queries.find((q) => q.get("flag") === "audit" && q.get("size") === "20")!;
    expect(list.get("status")).toBe("pending");
    expect(list.get("sort")).toBe("createdAt,asc");
  });

  it("sorts the pending queue by uncertainty", async () => {
    serveQueue({ pending: [mapping()] });
    renderApp("/queue?view=pending");
    const user = userEvent.setup();
    await screen.findByText("Regulation 11(3)");
    await user.click(screen.getByRole("combobox", { name: "Sort" }));
    await user.click(await screen.findByRole("option", { name: "Most uncertain first" }));
    await waitFor(() => expect(queries.at(-1)?.get("sort")).toBe("uncertainty,desc"));
  });

  it("approves with an optional comment", async () => {
    serveQueue({ pending: [mapping()] });
    renderApp("/queue?view=pending");
    const user = userEvent.setup();
    await screen.findByText("Regulation 11(3)");
    await user.click(within(rowOf("Regulation 11(3)")).getByRole("button", { name: "Approve" }));
    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Approve" }));
    await waitFor(() => expect(decisions).toEqual([{ path: `${PLAIN_ID}/approve`, body: { comment: null } }]));
    expect(await screen.findByText("Regulation 11(3) - CGL-G02 v1")).toBeInTheDocument(); // the notification
  });

  it("requires a reason to reject", async () => {
    serveQueue({ pending: [mapping()] });
    renderApp("/queue?view=pending");
    const user = userEvent.setup();
    await screen.findByText("Regulation 11(3)");
    await user.click(within(rowOf("Regulation 11(3)")).getByRole("button", { name: "Reject" }));
    const dialog = await screen.findByRole("dialog");
    const reject = within(dialog).getByRole("button", { name: "Reject" });
    expect(reject).toBeDisabled();
    await user.type(within(dialog).getByLabelText(/Reason/), "  Conflicts: 15 days where 14 are required.  ");
    await user.click(reject);
    await waitFor(() =>
      expect(decisions).toEqual([
        { path: `${PLAIN_ID}/reject`, body: { comment: "Conflicts: 15 days where 14 are required." } },
      ]),
    );
  });

  it("explains when another reviewer decided first", async () => {
    serveQueue({ pending: [mapping()] });
    server.use(
      http.post("/api/mappings/:id/approve", () =>
        problem(409, "mapping-already-decided", "Mapping already decided",
          "Mapping was already rejected by Synthetic Reviewer B at 2026-10-19T05:00:00Z."),
      ),
    );
    renderApp("/queue?view=pending");
    const user = userEvent.setup();
    await screen.findByText("Regulation 11(3)");
    await user.click(within(rowOf("Regulation 11(3)")).getByRole("button", { name: "Approve" }));
    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Approve" }));
    expect(await within(dialog).findByRole("alert")).toHaveTextContent("already rejected by Synthetic Reviewer B");
    expect(within(dialog).getByRole("button", { name: "Close and reload" })).toBeInTheDocument();
  });

  it("disables approve and reject on the reviewer's own mapping, with the reason", async () => {
    serveQueue({ pending: [ownMapping()] });
    renderApp("/queue?view=pending");
    await screen.findByText("Regulation 11(3)");
    const row = rowOf("Regulation 11(3)");
    expect(within(row).getByRole("button", { name: "Approve" })).toBeDisabled();
    expect(within(row).getByRole("button", { name: "Reject" })).toBeDisabled();
    expect(within(row).getByText("Created by you")).toBeInTheDocument();
  });

  it("offers no decisions to a viewer", async () => {
    backend.user = { ...REVIEWER, role: "viewer" };
    serveQueue({ pending: [mapping()] });
    renderApp("/queue?view=pending");
    await screen.findByText("Regulation 11(3)");
    expect(screen.queryByRole("button", { name: "Approve" })).not.toBeInTheDocument();
  });

  it("shows the server's problem when the list fails", async () => {
    server.use(http.get("/api/mappings", () => problem(400, "invalid-input", "Invalid input", "Sort 'x' is not allowed.")));
    renderApp("/queue?view=pending");
    expect(await screen.findAllByText("Sort 'x' is not allowed.")).not.toHaveLength(0);
  });
});
