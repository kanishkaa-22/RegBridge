import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { PAGE_ROUTES } from "../app/App";
import coverageCells from "../test/fixtures/coverage-cells.json";
import impacts from "../test/fixtures/impacts.json";
import importPending from "../test/fixtures/import-pending.json";
import reworded from "../test/fixtures/requirement-reworded.json";
import runDetailJson from "../test/fixtures/suggestion-run-detail.json";
import { conflict, conflictArtifact, conflictHistory, pendingPage } from "../test/mappings";
import { renderApp } from "../test/render";
import { ADMIN, backend, resetBackend, REVIEWER, server, type Me } from "../test/server";
import { entryAnchor, HINT_KEY, HINT_TEXT, HOVER_DELAY_MS, readHintDismissed } from "./PageGuide";
import {
  coverageExample, GUIDE_IDS, guideEntry, impactsExample, PAGE_GUIDES, queueExample, RULES, shareText,
  type GuideEntry, type GuideId,
} from "./pageGuides";

const runDetail = runDetailJson as { run: { id: string } | null };

/** Where each page is shown in these tests, and what shows it has loaded its data (a table, a card). */
const VISIT: Record<string, { url: string; loaded: () => Promise<unknown>; as?: Me }> = {
  "/": { url: "/", loaded: () => screen.findByRole("table", { name: "AI suggestions per model version" }) },
  "/queue": { url: "/queue?view=pending", loaded: () => screen.findByRole("table", { name: "Mappings" }) },
  "/mappings/:id": { url: `/mappings/${conflict.id}`, loaded: () => screen.findByText("15 days", { selector: "mark" }) },
  "/coverage": { url: "/coverage", loaded: () => screen.findByRole("table", { name: "Coverage matrix" }) },
  "/impacts": { url: "/impacts", loaded: () => screen.findAllByText("Decided on the old version:") },
  "/ai-evidence": { url: "/ai-evidence", loaded: () => screen.findAllByText("Every round") },
  "/requirements": { url: "/requirements", loaded: () => screen.findByRole("table", { name: "Requirements" }) },
  "/requirements/:id": {
    url: `/requirements/${reworded.id}`,
    loaded: () => screen.findByRole("table", { name: "Applicability" }),
  },
  "/imports": { url: "/imports", loaded: () => screen.findByRole("table", { name: "Imports" }) },
  "/imports/new": { url: "/imports/new", loaded: () => screen.findByText("1. The regulation document") },
  "/imports/:id": {
    url: `/imports/${importPending.id}`,
    loaded: () => screen.findByRole("table", { name: "Sections in this import" }),
  },
  "/ai-runs": { url: "/ai-runs", loaded: () => screen.findByRole("table", { name: "Runs" }) },
  "/ai-runs/:id": {
    url: `/ai-runs/${runDetail.run!.id}`,
    loaded: () => screen.findByRole("table", { name: "Suggestions of this run" }),
  },
  "/admin": { url: "/admin", loaded: () => screen.findByRole("table", { name: "Users" }), as: ADMIN },
};

const DRAWER_NAME = /^How to read this page/;
/** The drawer (popovers are dialogs too, so it is found by its title). */
const findDrawer = () => screen.findByRole("dialog", { name: DRAWER_NAME });

/** Sentences in a short definition: a split after . ? or ! followed by a space and a capital letter. */
export function sentenceCount(text: string): number {
  return text.trim().split(/(?<=[.?!])\s+(?=[A-Z])/).length;
}

const allText = (id: GuideId) => {
  const guide = PAGE_GUIDES[id];
  return [...(guide.entries as GuideEntry[]).flatMap((entry) => [entry.short, entry.text]), ...guide.todo].join("\n");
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

describe("the sentence counter used on short definitions", () => {
  it("splits after a full stop, question or exclamation mark followed by a capital", () => {
    expect(sentenceCount("One. Two.")).toBe(2);
    expect(sentenceCount("Is it? Yes! Done.")).toBe(3);
  });

  it("does not split inside a sentence: decimals, versions, lower-case after a stop, no space", () => {
    expect(sentenceCount("Average precision 1.0 is perfect.")).toBe(1);
    expect(sentenceCount("Model 0+cold.bge-small.f1 made it.")).toBe(1);
    expect(sentenceCount("approved (green) or rejected (red). decisions are final.")).toBe(1);
    expect(sentenceCount("CGL-G02 v1.Version one.")).toBe(1);
  });
});

describe("every page has a drawer guide, and every entry a short definition", () => {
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

  it("each entry has a short definition of 1 or 2 sentences (at most 240 characters) and a full text", () => {
    for (const id of GUIDE_IDS) {
      for (const entry of PAGE_GUIDES[id].entries as GuideEntry[]) {
        const where = `${id} / ${entry.term}`;
        expect(entry.short.length, where).toBeGreaterThan(10);
        expect(entry.short.length, where).toBeLessThanOrEqual(240);
        expect(sentenceCount(entry.short), where).toBeLessThanOrEqual(2);
        expect(entry.text.length, where).toBeGreaterThanOrEqual(entry.short.length - 60);
      }
    }
  });

  it("states the four rules exactly where they apply", () => {
    expect(allText("coverage")).toContain(RULES.covered);
    expect(allText("dashboard")).toContain(RULES.covered);
    expect(allText("coverage")).toContain(RULES.notApplicable);
    expect(allText("impacts")).toContain(RULES.carryForward);
    expect(allText("mappingDetail")).toContain(RULES.carryForward);
    expect(allText("queue")).toContain(RULES.approved);
    expect(allText("mappingDetail")).toContain(RULES.approved);
    expect(RULES).toEqual({
      covered: "Covered requires an approved mapping to an artifact in force on the as-of date.",
      notApplicable: "Not applicable requires a proposer and a different confirmer: one reviewer proposes it with a reason, another reviewer confirms it.",
      carryForward: "Carry forward creates a pending suggestion, never an approval: another reviewer still decides it.",
      approved: "Approved means the artifact addresses AND complies with the requirement, so conflicting artifacts are rejected.",
    });
  });

  for (const page of PAGE_ROUTES) {
    it(`${page.path}: no open card; a closed drawer behind a button; every header and badge defined`, async () => {
      backend.user = VISIT[page.path]!.as ?? REVIEWER;
      renderApp(VISIT[page.path]!.url);
      await VISIT[page.path]!.loaded();
      expect(screen.queryByRole("region", { name: "How to read this page" })).toBeNull();
      expect(screen.queryByText(PAGE_GUIDES[page.guide].answers)).toBeNull(); // closed by default
      expect(document.querySelectorAll("[data-guide-missing]")).toHaveLength(0);

      const main = document.querySelector("main")!;
      for (const header of Array.from(main.querySelectorAll("th"))) {
        const marked = header.querySelector("[data-guide-entry]");
        expect(marked, `header "${header.textContent}" on ${page.path}`).not.toBeNull();
        expect(guideEntry(page.guide, marked!.getAttribute("data-guide-entry")!)?.short).toBeTruthy();
      }
      for (const badge of Array.from(main.querySelectorAll(".mantine-Badge-root"))) {
        const marked = badge.closest("[data-guide-entry]");
        expect(marked, `badge "${badge.textContent}" on ${page.path}`).not.toBeNull();
        expect(guideEntry(page.guide, marked!.getAttribute("data-guide-entry")!)?.short,
          `badge "${badge.textContent}" on ${page.path}`).toBeTruthy();
      }

      await userEvent.setup().click(screen.getByRole("button", { name: "How to read this page" }));
      const drawer = await findDrawer();
      expect(within(drawer).getByText(PAGE_GUIDES[page.guide].answers)).toBeInTheDocument();
      expect(within(drawer).getByText("Example")).toBeInTheDocument();
      for (const entry of PAGE_GUIDES[page.guide].entries as GuideEntry[]) {
        expect(drawer.querySelector(`#${entryAnchor(entry.term)}`), entry.term).not.toBeNull();
      }
    });
  }
});

describe("short definitions on the page", () => {
  const AI = (PAGE_GUIDES.queue.entries as GuideEntry[]).find((e) => e.term === "AI")!;

  it("open after the hover pause on a header's icon, and More... opens the drawer at that entry", async () => {
    renderApp("/queue?view=pending");
    await screen.findByRole("table", { name: "Mappings" });
    const user = userEvent.setup();
    const started = Date.now();
    await user.hover(screen.getByRole("button", { name: 'What "AI" means' }));
    expect(screen.queryByText(AI.short)).toBeNull(); // not at once: the pause keeps tables from flickering
    expect(await screen.findByText(AI.short)).toBeInTheDocument();
    expect(Date.now() - started).toBeGreaterThanOrEqual(HOVER_DELAY_MS - 50);
    expect(screen.queryByRole("dialog", { name: DRAWER_NAME })).toBeNull();

    await user.click(screen.getByRole("button", { name: "More…" }));
    const drawer = await findDrawer();
    const entry = drawer.querySelector(`#${entryAnchor("AI")}`)!;
    expect(entry).toHaveAttribute("data-focused", "true");
    expect(entry).toHaveTextContent(AI.text);
    await waitFor(() => expect(entry).toHaveFocus());

    await user.keyboard("{Escape}");
    await waitFor(() => expect(screen.queryByRole("dialog", { name: DRAWER_NAME })).toBeNull());
    expect(screen.queryByText(AI.short)).toBeNull();
  });

  it("close after the pause when the mouse leaves", async () => {
    renderApp("/queue?view=pending");
    await screen.findByRole("table", { name: "Mappings" });
    const user = userEvent.setup();
    const icon = screen.getByRole("button", { name: 'What "AI" means' });
    await user.hover(icon);
    await screen.findByText(AI.short);
    await user.unhover(icon);
    expect(screen.getByText(AI.short)).toBeInTheDocument(); // still there during the pause
    await waitFor(() => expect(screen.queryByText(AI.short)).toBeNull());
  });

  it("open at once on keyboard focus; Enter opens the drawer at the entry", async () => {
    renderApp("/queue?view=pending");
    await screen.findByRole("table", { name: "Mappings" });
    const confidence = document.querySelector('[data-guide-entry="Confidence"]') as HTMLElement;
    act(() => confidence.focus());
    const short = guideEntry("queue", "Confidence")!.short;
    expect(await screen.findByText(short)).toBeInTheDocument();
    const user = userEvent.setup();
    await user.keyboard("{Enter}");
    const drawer = await findDrawer();
    expect(drawer.querySelector(`#${entryAnchor("Confidence")}`)).toHaveAttribute("data-focused", "true");

    // closing the drawer gives the focus back to the term, which must not open the definition again
    await user.keyboard("{Escape}");
    await waitFor(() => expect(screen.queryByRole("dialog", { name: DRAWER_NAME })).toBeNull());
    await waitFor(() => expect(confidence).toHaveFocus());
    expect(screen.queryByText(short)).toBeNull();
  });

  it("open on a tap (touch has no hover), and show a flag's full text under the definition", async () => {
    renderApp(`/queue?view=pending`);
    await screen.findByRole("table", { name: "Mappings" });
    const flagged = pendingPage.items.find((item) => item.flags.length > 0)!;
    const term = document.querySelector('[data-guide-entry$=" flag"]') as HTMLElement;
    fireEvent.pointerEnter(term, { pointerType: "touch" });
    await new Promise((resolve) => setTimeout(resolve, HOVER_DELAY_MS + 50));
    const short = guideEntry("queue", term.getAttribute("data-guide-entry")!)!.short;
    expect(screen.queryByText(short)).toBeNull(); // a touch "enter" is no hover
    fireEvent.click(term);
    expect(await screen.findByText(short)).toBeInTheDocument();
    expect(flagged.flags.some((flag) => screen.queryByText(flag) !== null)).toBe(true);
  });

  it("the guide button opens the drawer with the worked example from the first row; it never opens by itself", async () => {
    renderApp("/queue?view=pending");
    await screen.findByRole("table", { name: "Mappings" });
    expect(screen.queryByRole("dialog", { name: DRAWER_NAME })).toBeNull();
    await userEvent.setup().click(screen.getByRole("button", { name: "How to read this page" }));
    const drawer = await findDrawer();
    expect(within(drawer).getByText(queueExample(pendingPage.items[0] as never))).toBeInTheDocument();
  });
});

describe("the first-visit hint", () => {
  it("shows one line on a first visit; dismissed, it stays away", async () => {
    window.localStorage.removeItem(HINT_KEY);
    const first = renderApp("/queue?view=pending");
    expect(await screen.findByText(HINT_TEXT)).toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole("button", { name: "Dismiss the hint" }));
    expect(screen.queryByText(HINT_TEXT)).toBeNull();
    expect(window.localStorage.getItem(HINT_KEY)).toBe("1");
    first.unmount();
    renderApp("/coverage");
    await screen.findByRole("table", { name: "Coverage matrix" });
    expect(screen.queryByText(HINT_TEXT)).toBeNull();
  });

  it("shows when the browser's storage can't be used, and closing it doesn't fail", async () => {
    const get = vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
      throw new Error("blocked");
    });
    const set = vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
      throw new Error("blocked");
    });
    expect(readHintDismissed()).toBe(false);
    renderApp("/ai-evidence");
    await userEvent.setup().click(await screen.findByRole("button", { name: "Dismiss the hint" }));
    expect(screen.queryByText(HINT_TEXT)).toBeNull();
    get.mockRestore();
    set.mockRestore();
  });
});

describe("shares with their counts", () => {
  it("show the percentage with the counts it comes from", () => {
    expect(shareText(9, 10)).toBe("90% (9 of 10)");
    expect(shareText(1, 3)).toBe("33% (1 of 3)");
    expect(shareText(0, 0)).toBe("-");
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

  it("fall back to a fixed example when the page is empty", async () => {
    expect(queueExample(undefined)).toBe(PAGE_GUIDES.queue.fallbackExample);
    expect(coverageExample(undefined)).toBe(PAGE_GUIDES.coverage.fallbackExample);
    server.use(http.get("/api/mappings", () => HttpResponse.json({ ...pendingPage, items: [], totalItems: 0 })));
    renderApp("/queue?view=pending");
    await screen.findByText("Nothing here.");
    await userEvent.setup().click(screen.getByRole("button", { name: "How to read this page" }));
    expect(await screen.findByText(PAGE_GUIDES.queue.fallbackExample)).toBeInTheDocument();
  });
});
