import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it } from "vitest";
import type { components } from "../api/schema";
import metricsJson from "../test/fixtures/ai-metrics.json";
import detailJson from "../test/fixtures/suggestion-run-detail.json";
import runsJson from "../test/fixtures/suggestion-runs.json";
import { renderApp } from "../test/render";
import { firstLook, formatDuration, reviewTimeText } from "../help/pageGuides";
import { backend, resetBackend, REVIEWER, server } from "../test/server";

type Runs = components["schemas"]["PageResponseSuggestionRunSummary"];
type Detail = components["schemas"]["SuggestionRunDetail"];

// real captured responses (the seed's run); variants are copies with a few fields changed
const runsPage = runsJson as unknown as Runs;
const detail = detailJson as unknown as Detail;
const seedRun = runsPage.items[0]!;
const laterRun = {
  ...seedRun, id: "2d0d7c4e-5555-4c4c-8d8d-000000000005", modelVersion: "1+anchored.bge-small.f1",
  createdAt: "2026-10-18T05:00:00Z", idempotencyKey: "a3f9c0de",
  counts: { submitted: 12, created: 8, skipped: 4 },
  skippedByReason: { pair_exists: 3, requirement_superseded: 1 },
  decided: { pending: 6, approved: 2, rejected: 0 },
};

beforeEach(() => {
  resetBackend();
  backend.user = REVIEWER;
});

describe("AI runs", () => {
  it("adds up each model version with approved of decided as a share with its counts, synthetic labelled", async () => {
    renderApp("/ai-runs");
    const table = await screen.findByRole("table", { name: "Per model version" });
    const row = within(table).getByRole("link", { name: `${seedRun.model} ${seedRun.modelVersion}` }).closest("tr")!;
    const decided = seedRun.decided!;
    expect(within(row).getAllByRole("cell").map((cell) => cell.textContent)).toEqual([
      `${seedRun.model} ${seedRun.modelVersion}synthetic`, "1", String(seedRun.counts!.created),
      String(decided.pending), String(decided.approved), String(decided.rejected),
      `${Math.round((decided.approved / (decided.approved + decided.rejected)) * 100)}% (${decided.approved} of ${decided.approved + decided.rejected})`,
      "Not enough decisions yet (n = 0)", // the seed's run has no audit sample
      "Not enough timed decisions yet (n = 0)", // and no decision on the detail page yet
    ]);
    expect(within(row).getByRole("link")).toHaveAttribute("href",
      `/ai-runs?model=${seedRun.model}&version=${seedRun.modelVersion}`);
  });

  it("lists the runs, newest version first, and filters by model and version in the address", async () => {
    const asked: URLSearchParams[] = [];
    const both = { ...runsPage, items: [laterRun, seedRun], totalItems: 2 };
    server.use(http.get("/api/suggestion-runs", ({ request }) => {
      asked.push(new URL(request.url).searchParams);
      return HttpResponse.json(both);
    }));
    renderApp("/ai-runs");
    const versions = await screen.findByRole("table", { name: "Per model version" });
    const names = within(versions).getAllByRole("link").map((link) => link.textContent);
    expect(names).toEqual([`${seedRun.model} ${laterRun.modelVersion}`, `${seedRun.model} ${seedRun.modelVersion}`]);
    // the version link filters the runs; a "+" in a version must survive the address (a raw + would read as a space)
    await userEvent.setup().click(within(versions).getByRole("link", { name: `${seedRun.model} ${laterRun.modelVersion}` }));
    await waitFor(() => expect(asked.some((query) => query.get("modelVersion") === laterRun.modelVersion)).toBe(true));
    const filtered = asked.find((query) => query.get("modelVersion") === laterRun.modelVersion)!;
    expect(filtered.get("model")).toBe(seedRun.model);
    expect(filtered.get("sort")).toBe("createdAt,desc");
    const runs = await screen.findByRole("table", { name: "Runs" });
    expect(within(runs).getByText("6 pending, 2 approved, 0 rejected")).toBeInTheDocument();
  });
});

describe("audit precision and miss rate (a first look)", () => {
  type Metrics = components["schemas"]["AiMetrics"];
  const metrics = metricsJson as unknown as Metrics;

  it("shows a share only from the minimum number of decisions, else how many there are", () => {
    expect(firstLook(9, 12, 10)).toBe("75% (9 of 12)");
    expect(firstLook(10, 10, 10)).toBe("100% (10 of 10)");
    expect(firstLook(2, 9, 10)).toBe("Not enough decisions yet (n = 9)");
    expect(firstLook(0, 0, 10)).toBe("Not enough decisions yet (n = 0)");
  });

  it("review time in words, only from 10 timed decisions", () => {
    expect(formatDuration(45)).toBe("45 s");
    expect(formatDuration(100)).toBe("1 min 40 s");
    expect(formatDuration(720)).toBe("12 min");
    expect(formatDuration(59.6)).toBe("1 min");
    expect(reviewTimeText(100, 12, 10)).toBe("1 min 40 s (12 timed decisions)");
    expect(reviewTimeText(100, 9, 10)).toBe("Not enough timed decisions yet (n = 9)");
    expect(reviewTimeText(null, 0, 10)).toBe("Not enough timed decisions yet (n = 0)");
  });

  it("right after a reset (the real captured state): not enough decisions for either figure", async () => {
    renderApp("/ai-runs");
    const table = await screen.findByRole("table", { name: "Per model version" });
    // the version both fixtures have: the seed's run
    const seed = metrics.perModelVersion.find((v) => v.model === seedRun.model && v.modelVersion === seedRun.modelVersion)!;
    const row = within(table).getByRole("link", { name: `${seed.model} ${seed.modelVersion}` }).closest("tr")!;
    expect(row).toHaveTextContent(`Not enough decisions yet (n = ${seed.auditApproved + seed.auditRejected})`);
    expect(row).toHaveTextContent(`Not enough timed decisions yet (n = ${seed.reviewTime!.timedDecisions})`);
    const missTotal = metrics.missRate!.manualApproved + metrics.missRate!.aiSuggestedApproved;
    expect(await screen.findByTestId("miss-rate")).toHaveTextContent(`Not enough decisions yet (n = ${missTotal})`);
  });

  it("with enough decisions: the shares with their counts", async () => {
    const first = metrics.perModelVersion[0]!;
    server.use(
      http.get("/api/ai-metrics", () => HttpResponse.json({
        ...metrics,
        perModelVersion: [{ ...first, auditApproved: 9, auditRejected: 3, reviewTime: { medianSeconds: 100, timedDecisions: 12 } },
          ...metrics.perModelVersion.slice(1)],
        missRate: { manualApproved: 2, aiSuggestedApproved: 10 },
      })),
      http.get("/api/suggestion-runs", () =>
        HttpResponse.json({ ...runsPage, items: [{ ...seedRun, model: first.model, modelVersion: first.modelVersion }] })),
    );
    renderApp("/ai-runs");
    const table = await screen.findByRole("table", { name: "Per model version" });
    expect(await within(table).findByText("75% (9 of 12)")).toBeInTheDocument();
    expect(within(table).getByText("1 min 40 s (12 timed decisions)")).toBeInTheDocument();
    expect(await screen.findByTestId("miss-rate")).toHaveTextContent("17% (2 of 12)");
  });
});

describe("one run", () => {
  it("shows its counts, nothing skipped, and every suggestion with its status, linked", async () => {
    renderApp(`/ai-runs/${seedRun.id}`);
    const table = await screen.findByRole("table", { name: "Suggestions of this run" });
    expect(within(table).getAllByRole("row")).toHaveLength(detail.mappings.length + 1);
    expect(screen.getByText("Nothing skipped: every suggestion was created.")).toBeInTheDocument();
    expect(screen.getByText("none")).toBeInTheDocument(); // no idempotency key
    const first = detail.mappings[0]!;
    expect(within(table).getAllByRole("link", { name: first.section! })
      .some((link) => link.getAttribute("href") === `/mappings/${first.id}`)).toBe(true);
    const superseded = detail.mappings.filter((mapping) => !mapping.requirementCurrent).length;
    expect(within(table).queryAllByText("superseded")).toHaveLength(superseded);
    expect(within(table).getAllByText("Conflict").length).toBeGreaterThan(0);
  });

  it("lists what was skipped by reason, each defined, and the idempotency key", async () => {
    server.use(http.get("/api/suggestion-runs/:id", () => HttpResponse.json({ run: laterRun, mappings: [] })));
    renderApp(`/ai-runs/${laterRun.id}`);
    const skipped = await screen.findByRole("table", { name: "Skipped by reason" });
    expect(within(skipped).getByText("pair_exists").closest("tr")).toHaveTextContent("pair_exists3");
    expect(within(skipped).getByText("requirement_superseded").closest("tr")).toHaveTextContent("requirement_superseded1");
    expect(screen.getByText("a3f9c0de")).toBeInTheDocument();
    expect(screen.getByText("This run created no suggestions.")).toBeInTheDocument();
    await userEvent.setup().hover(within(skipped).getByText("pair_exists"));
    expect(await screen.findByText(/A mapping for this requirement and artifact already exists/)).toBeInTheDocument();
  });
});
