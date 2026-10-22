import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { VisibleTimer } from "../mapping/visibleTime";
import { renderApp } from "../test/render";
import { backend, resetBackend, REVIEWER, server } from "../test/server";
import {
  approved, approvedHistory, conflict, conflictArtifact, conflictHistory, ownMapping, type MappingItem,
} from "../test/mappings";

/** The detail page's three requests, answered with real responses. */
function serveDetail(item: MappingItem, history = conflictHistory) {
  server.use(
    http.get("/api/mappings/:id", () => HttpResponse.json(item)),
    http.get("/api/mappings/:id/history", () => HttpResponse.json(history)),
    http.get("/api/artifacts/:id", () => HttpResponse.json({ ...conflictArtifact, id: item.artifact!.id })),
  );
}

const historyCard = () => screen.getByRole("heading", { name: "History" }).parentElement!;

describe("mapping detail", () => {
  beforeEach(() => {
    resetBackend();
    backend.user = REVIEWER;
  });

  it("marks the conflicting figures in both real texts and lists them", async () => {
    serveDetail(conflict);
    renderApp(`/mappings/${conflict.id}`);
    await screen.findByText("Conflicting figures (marked in both texts)");
    await screen.findByText("15 days", { selector: "mark" }); // the artifact's text has arrived
    // the seed's requirement writes the number in words
    expect(screen.getByText("fourteen", { selector: "mark" })).toBeInTheDocument();
    expect(document.body).toHaveTextContent(
      "The artifact says 15 days, the requirement says 14 days (written differently in the text, marked).");
  });

  it("shows the AI's rationale, the flags and the history", async () => {
    serveDetail(conflict);
    renderApp(`/mappings/${conflict.id}`);
    expect(await screen.findAllByText(conflict.rationale!)).not.toHaveLength(0);
    expect(screen.getByText(/The figures differ/)).toBeInTheDocument();
    const event = conflictHistory.events[0]!;
    expect(await within(historyCard()).findByText(event.summary!)).toBeInTheDocument();
    // a creation's fields are not listed (its summary says it all)
    expect(within(historyCard()).queryByText(/^artifact_id:/)).not.toBeInTheDocument();
  });

  it("lists what a later change changed, oldest event first", async () => {
    serveDetail(approved, approvedHistory);
    renderApp(`/mappings/${approved.id}`);
    const summaries = approvedHistory.events.map((event) => event.summary!);
    await screen.findByRole("heading", { name: "History" });
    await within(historyCard()).findByText(summaries[0]!);
    const order = summaries.map((summary) =>
      Array.from(historyCard().querySelectorAll("*")).findIndex((element) => element.textContent === summary));
    expect(order.every((index) => index >= 0)).toBe(true);
    expect([...order].sort((a, b) => a - b)).toEqual(order);
    expect(within(historyCard()).getByText("status: pending -> approved")).toBeInTheDocument();
    expect(screen.getByText(`approved by ${approved.reviewerName}`)).toBeInTheDocument();
  });

  it("explains maker-checker on one's own mapping instead of offering the buttons", async () => {
    const own = ownMapping();
    serveDetail(own);
    renderApp(`/mappings/${own.id}`);
    // said on the page, and given to each button as its description
    expect(await screen.findByRole("alert")).toHaveTextContent(/You created this mapping, so another reviewer must decide it/);
    expect(screen.getByRole("button", { name: "Approve" })).toHaveAttribute("aria-disabled", "true");
    expect(screen.getByText(/Note from Synthetic Reviewer A:/)).toBeInTheDocument();
  });
});

describe("the review time sent with a decision", () => {
  beforeEach(() => {
    resetBackend();
    backend.user = REVIEWER;
  });

  it("counts only the time the page was visible", () => {
    let now = 0;
    const timer = new VisibleTimer(() => now, true);
    now = 10_000;
    timer.visibilityChanged(false); // another tab for 20 s: not counted
    now = 30_000;
    timer.visibilityChanged(true);
    now = 35_400;
    expect(timer.seconds()).toBe(15);
    const hiddenAtStart = new VisibleTimer(() => now, false);
    now = 99_000;
    expect(hiddenAtStart.seconds()).toBe(0);
  });

  it("is sent from the detail page with approve", async () => {
    let clock = 1_000;
    vi.spyOn(performance, "now").mockImplementation(() => clock);
    let sent: unknown = null;
    serveDetail(conflict);
    server.use(http.post("/api/mappings/:id/approve", async ({ request }) => {
      sent = await request.json();
      return HttpResponse.json({ ...conflict, status: "approved" });
    }));
    renderApp(`/mappings/${conflict.id}`);
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Approve" }));
    clock += 95_000; // 95 s of reading the two texts
    await user.click(within(await screen.findByRole("dialog")).getByRole("button", { name: "Approve" }));
    await waitFor(() => expect(sent).toEqual({ comment: null, reviewSeconds: 95 }));
  });
});
