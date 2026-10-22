import { mkdirSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { expect, request, test, type APIRequestContext, type Browser, type Page } from "@playwright/test";
import { E2E_PORT } from "../playwright.config";
import { watch } from "./watch";

/**
 * What the accuracy and time figures look like with enough decisions. TEST DATA, on the throwaway database only: the
 * AI service submits a run with audit-flagged suggestions, Reviewer A adds a few mappings by hand, and Reviewer B
 * decides them all with review times, through the real API (the same rules apply: maker-checker, plausible times).
 * Nothing like this is ever done to regbridge_dev or regbridge: the demo database keeps saying "not enough decisions
 * yet" until people have really decided enough.
 *
 * It runs last (the file name sorts after the others): it changes a lot of data. With REGBRIDGE_CAPTURE_SCREENS=1 it
 * saves docs/demo/screens/{dashboard,ai-runs}-test-data.png, marked TEST DATA, for the demo script.
 */
const root = resolve(dirname(fileURLToPath(import.meta.url)), "..", "..");
const SCREENS = resolve(root, "docs", "demo", "screens");
const BASE = `http://localhost:${E2E_PORT}`;
const PASSWORD = "RegBridge-Demo-2026";
const DEMO_KEY = "rbk_demoaisvc001_SYNTHETIC-demo-key-not-secret-0123456789abc"; // documented synthetic demo key
const MODEL = { name: "test-data-ranker", version: "1.0+test-data" };
const capture = process.env.REGBRIDGE_CAPTURE_SCREENS === "1";

interface Session {
  page: Page;
  /** POST as this person, with the CSRF token of their session. */
  post: (path: string, body: unknown) => Promise<unknown>;
}

async function person(browser: Browser, email: string): Promise<Session> {
  const context = await browser.newContext({ baseURL: BASE });
  const page = await context.newPage();
  await page.goto("/");
  await page.getByLabel("Email").fill(email);
  await page.locator('input[type="password"]').fill(PASSWORD);
  await page.getByRole("button", { name: "Log in" }).click();
  await expect(page.getByText(/^Welcome,/)).toBeVisible({ timeout: 15_000 });
  const post = async (path: string, body: unknown) => {
    const token = (await context.cookies()).find((cookie) => cookie.name === "XSRF-TOKEN")?.value ?? "";
    const response = await context.request.post(path, { data: body, headers: { "X-XSRF-TOKEN": token } });
    expect(response.ok(), `${path}: ${response.status()} ${await response.text()}`).toBe(true);
    return response.json();
  };
  return { page, post };
}

/** Every item of a paged list. */
async function all<T>(api: APIRequestContext, path: string): Promise<T[]> {
  const items: T[] = [];
  for (let page = 0; ; page++) {
    const response = await api.get(`${path}${path.includes("?") ? "&" : "?"}page=${page}&size=100`);
    expect(response.ok(), path).toBe(true);
    const data = await response.json();
    items.push(...data.items);
    if (!data.hasNext) {
      return items;
    }
  }
}

/** A banner across the top, so a screenshot can't be mistaken for real figures. */
async function markTestData(page: Page) {
  await page.evaluate(() => {
    const banner = document.createElement("div");
    banner.textContent = "TEST DATA - throwaway database, decisions made by an automated test: not a measurement";
    Object.assign(banner.style, {
      position: "fixed", top: "0", left: "0", right: "0", zIndex: "10000", padding: "6px", textAlign: "center",
      background: "#c92a2a", color: "white", font: "600 14px sans-serif",
    });
    document.body.appendChild(banner);
  });
}

test("with enough decisions the figures become shares and medians (test data)", async ({ browser }) => {
  test.setTimeout(240_000);
  const ai = await request.newContext({ baseURL: BASE, extraHTTPHeaders: { "X-API-Key": DEMO_KEY } });
  const reviewerA = await person(browser, "reviewer.a@regbridge.local");
  const reviewerB = await person(browser, "reviewer.b@regbridge.local");
  const problems = await watch(reviewerB.page);

  // free pairs: a current requirement and an artifact in force today, no mapping yet
  const today = new Date().toISOString().slice(0, 10);
  const requirements = await all<{ id: string }>(ai, "/api/requirements");
  const artifacts = await all<{ id: string; productId: string }>(ai, `/api/artifacts?inForceOn=${today}`);
  // pairs confirmed not applicable (requirement x the artifact's product) would be skipped: leave them out
  const notApplicable = new Set((await all<{ active: boolean; kind: string; requirement: { id: string }; product: { id: string } }>(
    ai, "/api/applicability")).filter((d) => d.active && d.kind === "not_applicable")
    .map((d) => `${d.requirement.id} ${d.product.id}`));
  const taken = new Set<string>();
  for (const status of ["pending", "approved", "rejected"]) {
    for (const m of await all<{ requirement: { id: string }; artifact: { id: string } }>(ai, `/api/mappings?status=${status}`)) {
      taken.add(`${m.requirement.id} ${m.artifact.id}`);
    }
  }
  const free = requirements.flatMap((r) => artifacts
    .filter((a) => !notApplicable.has(`${r.id} ${a.productId}`))
    .map((a) => ({ requirementId: r.id, artifactId: a.id })))
    .filter((pair) => !taken.has(`${pair.requirementId} ${pair.artifactId}`));
  expect(free.length).toBeGreaterThan(30);

  // the AI service: one run, every suggestion in the audit sample (test data)
  const run = await ai.post("/api/suggestion-runs", {
    data: {
      model: MODEL, idempotencyKey: null,
      suggestions: free.slice(0, 20).map((pair) => ({
        ...pair, confidence: 0.6, rationale: "[TEST DATA] made by an automated test", flags: ["audit: random sample for evaluation"],
      })),
    },
  });
  expect(run.status()).toBe(201);
  const runResult = await run.json();
  const created: string[] = runResult.items
    .filter((item: { result: string }) => item.result === "created").map((item: { mappingId: string }) => item.mappingId);
  expect(created.length, JSON.stringify(runResult.run.skippedByReason)).toBeGreaterThanOrEqual(15);

  // Reviewer A adds three mappings by hand (the AI's "misses"); Reviewer B decides everything, with review times
  const manual: string[] = [];
  for (const pair of free.slice(20, 23)) {
    manual.push(((await reviewerA.post("/api/mappings", { ...pair, note: "[TEST DATA] added by hand" })) as { id: string }).id);
  }
  for (const [index, id] of created.entries()) {
    const reviewSeconds = 45 + ((index * 37) % 150); // 45 s to 3 min
    if (index % 4 === 3) {
      await reviewerB.post(`/api/mappings/${id}/reject`, { comment: "[TEST DATA] does not comply", reviewSeconds });
    } else {
      await reviewerB.post(`/api/mappings/${id}/approve`, { comment: null, reviewSeconds });
    }
  }
  for (const id of manual) {
    await reviewerB.post(`/api/mappings/${id}/approve`, { comment: null, reviewSeconds: 120 });
  }

  // the figures: shares and medians now, each with its count
  const page = reviewerB.page;
  await page.goto("/ai-runs");
  const versions = page.getByRole("table", { name: "Per model version" });
  const row = versions.locator("tr", { hasText: `${MODEL.name} ${MODEL.version}` });
  await expect(row).toContainText(/\d+% \(\d+ of \d+\)/);
  await expect(row).toContainText(/\(\d+ timed decisions\)/);
  await expect(page.getByTestId("miss-rate")).toContainText(/\d+% \(3 of \d+\)/);
  if (capture) {
    mkdirSync(SCREENS, { recursive: true });
    await markTestData(page);
    await page.screenshot({ path: resolve(SCREENS, "ai-runs-test-data.png"), fullPage: true });
  }
  await page.goto("/");
  await expect(page.getByTestId("median-review-time")).toContainText(/\(\d+ timed decisions\)/);
  if (capture) {
    await markTestData(page);
    await page.screenshot({ path: resolve(SCREENS, "dashboard-test-data.png"), fullPage: true });
  }
  expect(problems).toEqual([]);
  await ai.dispose();
});
