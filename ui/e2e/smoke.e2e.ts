import { expect, test, type Page } from "@playwright/test";
import { E2E_PORT } from "../playwright.config";
import { watch } from "./watch";

/**
 * The smoke test: the real app end to end (browser -> Spring Boot -> PostgreSQL with the seed), on the throwaway
 * database from global-setup.ts. A reviewer logs in, approves a pending AI suggestion, and finds the approval in the
 * mapping's history (written by the database's audit trigger). Swagger UI loads under its CSP. Every page is
 * watched for CSP violations and uncaught errors.
 */
const PASSWORD = "RegBridge-Demo-2026"; // the documented demo password of the synthetic seed users
const REVIEWER = { email: "reviewer.b@regbridge.local", name: "Synthetic Reviewer B" };

async function logIn(page: Page) {
  await page.goto("/");
  // the throwaway database is synthetic: the badge says so before anyone logs in (from the database, not a setting)
  await expect(page.getByTestId("environment-badge")).toHaveText("SYNTHETIC");
  await page.getByLabel("Email").fill(REVIEWER.email);
  await page.locator('input[type="password"]').fill(PASSWORD);
  await page.getByRole("button", { name: "Log in" }).click();
  await expect(page.getByRole("heading", { name: `Welcome, ${REVIEWER.name}` })).toBeVisible({ timeout: 15_000 });
}

test("a reviewer approves a pending AI suggestion and finds it in the mapping's history", async ({ page }) => {
  const problems = await watch(page);
  await logIn(page);

  await page.goto("/queue?view=pending");
  // a row the reviewer may decide (not one they created: maker-checker)
  const row = page.locator("tbody tr", {
    has: page.getByRole("button", { name: "Approve", exact: true, disabled: false }),
  }).first();
  await expect(row).toBeVisible({ timeout: 15_000 });
  const detail = await row.locator("a").first().getAttribute("href");
  expect(detail?.startsWith("/mappings/")).toBe(true);

  await row.getByRole("button", { name: "Approve", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Approve mapping" });
  await dialog.getByLabel("Comment (optional)").fill("E2E smoke test: addresses and complies.");
  await dialog.getByRole("button", { name: "Approve", exact: true }).click();
  await expect(dialog).toBeHidden();

  await page.goto(detail!);
  await expect(page.getByRole("heading", { name: "History" })).toBeVisible({ timeout: 15_000 });
  await expect(page.getByText("approved", { exact: true }).first()).toBeVisible();
  // the history's summary (the server quotes the comment with typographic quotes)
  const approval = page.getByText(`Approved by ${REVIEWER.name} with comment`);
  await expect(approval).toBeVisible();
  await expect(approval).toContainText("E2E smoke test: addresses and complies.");
  // the decision is final: no buttons left
  await expect(page.getByRole("button", { name: "Approve", exact: true })).toHaveCount(0);

  expect(problems).toEqual([]);
});

test("Swagger UI loads under its CSP and calls the API with the session", async ({ page }) => {
  const problems = await watch(page);
  await logIn(page);
  // warm-up only: the backend builds the API description on the first request (seconds normally, much longer on a
  // machine that is paging); Swagger UI below then gets the normal wait
  expect((await page.request.get("/v3/api-docs", { timeout: 60_000 })).ok()).toBe(true);
  await page.goto("/swagger-ui.html");
  const me = page.locator(".opblock-get", { hasText: "/api/auth/me" }).first();
  await expect(me).toBeVisible({ timeout: 20_000 });
  await me.locator(".opblock-summary").click();
  await me.getByRole("button", { name: "Try it out" }).click();
  await me.getByRole("button", { name: "Execute" }).click();
  await expect(me.locator(".live-responses-table tbody .response-col_status").first()).toHaveText("200");
  expect(problems).toEqual([]);
});

test("two hostnames keep two separate sessions in one browser (synthetic.localhost / real.localhost)", async ({ browser }) => {
  // One backend under two names is enough: the browser keeps cookies per host (not per port), so this is what keeps
  // the synthetic and the real instance from overwriting each other's session. *.localhost counts as secure, so the
  // Secure cookies work there over http.
  const context = await browser.newContext();
  const synthetic = await context.newPage();
  const real = await context.newPage();
  const problems = [await watch(synthetic), await watch(real)];
  for (const [page, host] of [[synthetic, "synthetic"], [real, "real"]] as const) {
    await page.goto(`http://${host}.localhost:${E2E_PORT}/`);
    await page.getByLabel("Email").fill(REVIEWER.email);
    await page.locator('input[type="password"]').fill(PASSWORD);
    await page.getByRole("button", { name: "Log in" }).click();
    await expect(page.getByRole("heading", { name: `Welcome, ${REVIEWER.name}` })).toBeVisible({ timeout: 15_000 });
  }
  const cookies = await context.cookies();
  for (const host of ["synthetic.localhost", "real.localhost"]) {
    expect(cookies.filter((cookie) => cookie.domain === host).map((cookie) => cookie.name).sort())
      .toEqual(["REGBRIDGE_SESSION", "XSRF-TOKEN"]);
  }

  // logging out on one host leaves the other one logged in
  await synthetic.getByRole("button", { name: new RegExp(REVIEWER.name) }).click();
  await synthetic.getByRole("menuitem", { name: "Log out" }).click();
  await expect(synthetic.getByRole("button", { name: "Log in" })).toBeVisible();
  await real.reload();
  await expect(real.getByRole("heading", { name: `Welcome, ${REVIEWER.name}` })).toBeVisible({ timeout: 15_000 });
  expect(problems.flat()).toEqual([]);
  await context.close();
});
