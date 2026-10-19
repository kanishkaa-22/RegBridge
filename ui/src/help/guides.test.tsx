import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { PAGE_ROUTES } from "../app/App";
import coverageCells from "../test/fixtures/coverage-cells.json";
import impacts from "../test/fixtures/impacts.json";
import { conflict, conflictArtifact, conflictHistory, pendingPage } from "../test/mappings";
import { renderApp } from "../test/render";
import { backend, resetBackend, REVIEWER, server } from "../test/server";
import { readGuideOpen } from "./PageGuide";
import {
  coverageExample, GUIDE_IDS, impactsExample, PAGE_GUIDES, queueExample, type GuideEntry,
} from "./pageGuides";

/** Where each page is shown in these tests, and what shows it has loaded its data (a table, a card). */
const VISIT: Record<string, { url: string; loaded: () => Promise<unknown> }> = {
  "/": { url: "/", loaded: () => screen.findByRole("table", { name: "AI suggestions per model version" }) },
  "/queue": { url: "/queue?view=pending", loaded: () => screen.findByRole("table", { name: "Mappings" }) },
  "/mappings/:id": { url: `/mappings/${conflict.id}`, loaded: () => screen.findByText("15 days", { selector: "mark" }) },
  "/coverage": { url: "/coverage", loaded: () => screen.findByRole("table", { name: "Coverage matrix" }) },
  "/impacts": { url: "/impacts", loaded: () => screen.findAllByText("Decided on the old version:") },
  "/ai-evidence": { url: "/ai-evidence", loaded: () => screen.findAllByText("Every round") },
};

beforeEach(() => {
  resetBackend();
  backend.user = REVIEWER;
  server.use(
    http.get(`/api/mappings/${conflict.id}`, () => HttpResponse.json(conflict)),
    http.get(`/api/mappings/${conflict.id}/history`, () => HttpResponse.json(conflictHistory)),
    http.get("/api/artifacts/:id", () => HttpResponse.json(conflictArtifact)),
  );
});

describe("every page has a guide", () => {
  it("each page in the router names a guide, and every guide belongs to a page", () => {
    expect(PAGE_ROUTES.map((page) => page.guide).sort()).toEqual([...GUIDE_IDS].sort());
    expect(Object.keys(VISIT).sort()).toEqual(PAGE_ROUTES.map((page) => page.path).sort());
  });

  it("each guide has its parts: what it answers, entries, an example, what to do, related pages", () => {
    for (const id of GUIDE_IDS) {
      const guide = PAGE_GUIDES[id];
      expect(guide.answers, id).toMatch(/\?$/);
      expect(guide.entries.length, id).toBeGreaterThan(3);
      expect(guide.todo.length, id).toBeGreaterThan(0);
      expect(guide.related.length, id).toBeGreaterThan(0);
      expect(guide.fallbackExample.length, id).toBeGreaterThan(40);
      const terms = (guide.entries as GuideEntry[]).map((entry) => entry.term);
      expect(new Set(terms).size, `${id}: a term listed twice`).toBe(terms.length);
    }
  });

  for (const page of PAGE_ROUTES) {
    it(`${page.path}: the guide is shown, and every column header has a guide entry with a help icon`, async () => {
      window.localStorage.removeItem(`regbridge.guide.${page.guide}`); // a first visit
      renderApp(VISIT[page.path]!.url);
      await VISIT[page.path]!.loaded();
      const guide = screen.getByRole("region", { name: "How to read this page" });
      expect(within(guide).getByText(PAGE_GUIDES[page.guide].answers)).toBeInTheDocument();
      expect(within(guide).getByText("Example")).toBeInTheDocument();
      expect(document.querySelectorAll("[data-guide-missing]")).toHaveLength(0);
      const headers = Array.from(document.querySelectorAll("th"));
      for (const header of headers) {
        expect(header.querySelector("[data-guide-entry]"), `header "${header.textContent}" on ${page.path}`)
          .not.toBeNull();
      }
    });
  }
});

describe("the guide card", () => {
  it("is open on the first visit, and remembered per page once closed", async () => {
    window.localStorage.removeItem("regbridge.guide.queue");
    const first = renderApp("/queue?view=pending");
    const toggle = await screen.findByRole("button", { name: /How to read this page/ });
    expect(toggle).toHaveAttribute("aria-expanded", "true");
    await userEvent.setup().click(toggle);
    expect(toggle).toHaveAttribute("aria-expanded", "false");
    expect(window.localStorage.getItem("regbridge.guide.queue")).toBe("closed");
    expect(window.localStorage.getItem("regbridge.guide.coverage")).toBe("closed"); // untouched (set by the test setup)
    first.unmount();
    renderApp("/queue?view=pending");
    expect(await screen.findByRole("button", { name: /How to read this page/ })).toHaveAttribute("aria-expanded", "false");
  });

  it("opens when the browser's storage can't be used", () => {
    const spy = vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
      throw new Error("blocked");
    });
    expect(readGuideOpen("queue")).toBe(true);
    spy.mockRestore();
  });

  it("explains a column in the header's tooltip, with the same text as the guide", async () => {
    renderApp("/queue?view=pending");
    await screen.findByRole("table", { name: "Mappings" });
    await userEvent.setup().hover(screen.getByRole("button", { name: 'What "AI" means' }));
    const entry = (PAGE_GUIDES.queue.entries as GuideEntry[]).find((e) => e.term === "AI")!;
    expect(await screen.findByText(entry.text)).toBeInTheDocument();
  });
});

describe("worked examples", () => {
  it("read the page's first row in a full sentence", () => {
    const item = pendingPage.items[0]!;
    const sentence = queueExample(item);
    expect(sentence).toContain(`${item.requirement!.section} of ${item.requirement!.regulationCitation}`);
    expect(sentence).toContain(`${item.artifact!.code} version ${item.artifact!.version}`);
    expect(sentence).toContain(`${Math.round(item.confidence! * 100)}% confidence`);
    const cell = coverageCells.items[0] as never;
    expect(coverageExample(cell)).toContain(coverageCells.items[0]!.section!);
    expect(impactsExample(impacts.items[0] as never)).toContain(impacts.items[0]!.source.decidedBy!);
  });

  it("fall back to a fixed example when the page is empty", () => {
    expect(queueExample(undefined)).toBe(PAGE_GUIDES.queue.fallbackExample);
    expect(coverageExample(undefined)).toBe(PAGE_GUIDES.coverage.fallbackExample);
  });

  it("are shown on an empty page too", async () => {
    window.localStorage.removeItem("regbridge.guide.queue");
    server.use(http.get("/api/mappings", () => HttpResponse.json({ ...pendingPage, items: [], totalItems: 0 })));
    renderApp("/queue?view=pending");
    await waitFor(() => expect(screen.getByText(PAGE_GUIDES.queue.fallbackExample)).toBeInTheDocument());
  });
});
