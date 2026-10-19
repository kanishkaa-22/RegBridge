import { screen, within } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it } from "vitest";
import { renderApp } from "../test/render";
import { backend, resetBackend, REVIEWER, server } from "../test/server";
import { ARTIFACT_ID, ARTIFACT_TEXT, CONFLICT_ID, conflictMapping, OWN_ID, ownMapping, type MappingItem } from "../test/mappings";

function serveDetail(item: MappingItem) {
  server.use(
    http.get("/api/mappings/:id", () => HttpResponse.json(item)),
    http.get("/api/mappings/:id/history", () =>
      HttpResponse.json({
        mappingId: item.id,
        current: null,
        events: [
          { auditId: 1, action: "INSERT", at: "2026-10-17T06:15:00Z", actor: { id: "x", name: "Synthetic AI service" },
            summary: "Suggested by the AI (regbridge-ranker 0+cold.bge-small.f1)",
            changes: [{ field: "origin", old: null, new: "ai_suggested" }] },
          { auditId: 2, action: "UPDATE", at: "2026-10-18T09:00:00Z", actor: { id: "y", name: "Synthetic Reviewer B" },
            summary: "Rejected", changes: [{ field: "status", old: "pending", new: "rejected" },
              { field: "reviewed_at", old: null, new: "2026-10-18T14:30:00+05:30" }] },
        ],
      }),
    ),
    http.get(`/api/artifacts/${ARTIFACT_ID}`, () => HttpResponse.json({ id: ARTIFACT_ID, body: ARTIFACT_TEXT })),
  );
}

describe("mapping detail", () => {
  beforeEach(() => {
    resetBackend();
    backend.user = REVIEWER;
  });

  it("marks the conflicting figures in both texts and lists them", async () => {
    serveDetail(conflictMapping());
    renderApp(`/mappings/${CONFLICT_ID}`);
    await screen.findByText("Conflicting figures (marked in both texts)");
    await screen.findByText("15 days", { selector: "mark" }); // the artifact's text has arrived
    expect(document.body).toHaveTextContent(
      "The artifact says 15 days, the requirement says 14 days (written differently in the text, marked).");
    expect(screen.getByText("fourteen", { selector: "mark" })).toBeInTheDocument();
    expect(screen.getByText(/resolve every grievance within/)).toBeInTheDocument();
  });

  it("shows the AI's rationale, the flags and the history, oldest first", async () => {
    serveDetail(conflictMapping());
    renderApp(`/mappings/${CONFLICT_ID}`);
    expect(await screen.findByText("Both describe resolving grievances within a deadline.")).toBeInTheDocument();
    expect(screen.getByText(/Random sample for evaluating the AI/)).toBeInTheDocument();
    const history = screen.getByRole("heading", { name: "History" }).parentElement!;
    const items = await within(history).findAllByText(/Suggested by the AI|Rejected/);
    expect(items.map((item) => item.textContent)).toEqual([
      "Suggested by the AI (regbridge-ranker 0+cold.bge-small.f1)", "Rejected",
    ]);
    expect(within(history).getByText("17 Oct 2026, 11:45 IST - Synthetic AI service")).toBeInTheDocument();
    expect(within(history).getByText("status: pending -> rejected")).toBeInTheDocument();
    expect(within(history).queryByText("origin: - -> ai_suggested")).not.toBeInTheDocument();
    expect(within(history).getByText("reviewed_at: - -> 2026-10-18T14:30:00+05:30")).toBeInTheDocument();
  });

  it("explains maker-checker on one's own mapping instead of offering the buttons", async () => {
    serveDetail(ownMapping());
    renderApp(`/mappings/${OWN_ID}`);
    expect(await screen.findByText(/You created this mapping, so another reviewer must decide it/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Approve" })).toBeDisabled();
    expect(screen.getByText(/Note from Synthetic Reviewer A:/)).toBeInTheDocument();
  });
});
