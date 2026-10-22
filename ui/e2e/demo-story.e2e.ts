import { readFileSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { expect, test, type Browser, type Page } from "@playwright/test";
import { E2E_PORT } from "../playwright.config";
import { watch } from "./watch";

/**
 * The 15-minute demo of docs/demo/demo-script.md, step by step, on the throwaway database (the seed; the reset
 * script's AI run is not part of it, so the queue opens on "All pending" here instead of the audit sample). Two
 * browser contexts stand for the script's two browser profiles: Reviewer A and Reviewer B. Every claim the script
 * makes about what you see is checked here, so the script can't silently go out of date.
 *
 * It includes the import demo of docs/demo/README.md exactly as written (the rows are read from the README and must be
 * verbatim in the demo document). With REGBRIDGE_CAPTURE_FIXTURES=1 it saves the import's real answers as fixtures for
 * the component tests (an import can't be captured from regbridge_dev without changing it).
 */
const root = resolve(dirname(fileURLToPath(import.meta.url)), "..", "..");
const DEMO = resolve(root, "docs", "demo");
const DOCUMENT = resolve(DEMO, "SYN-IRA-REG-2025-03-amendment-2026.txt");
const FIXTURES = resolve(root, "ui", "src", "test", "fixtures");
const PASSWORD = "RegBridge-Demo-2026";
const capture = process.env.REGBRIDGE_CAPTURE_FIXTURES === "1";

/** The batch rows of the README: each "Section: `...`" line and the text block after it (no regex: plain search). */
function demoRows(): { section: string; text: string }[] {
  const readme = readFileSync(resolve(DEMO, "README.md"), "utf-8").replaceAll("\r\n", "\n");
  const rows: { section: string; text: string }[] = [];
  let at = 0;
  for (;;) {
    const marker = readme.indexOf("Section: `", at);
    if (marker < 0) {
      return rows;
    }
    const sectionStart = marker + "Section: `".length;
    const section = readme.slice(sectionStart, readme.indexOf("`", sectionStart));
    const blockStart = readme.indexOf("```text\n", sectionStart) + "```text\n".length;
    const blockEnd = readme.indexOf("```", blockStart);
    rows.push({ section, text: readme.slice(blockStart, blockEnd).trim() });
    at = blockEnd + 3;
  }
}

/** A browser profile of its own (own session cookie), logged in. */
async function person(browser: Browser, email: string, name: string): Promise<{ page: Page; problems: string[] }> {
  const context = await browser.newContext({ baseURL: `http://localhost:${E2E_PORT}` });
  const page = await context.newPage();
  const problems = await watch(page);
  await page.goto("/");
  await page.getByLabel("Email").fill(email);
  await page.locator('input[type="password"]').fill(PASSWORD);
  await page.getByRole("button", { name: "Log in" }).click();
  await expect(page.getByRole("heading", { name: `Welcome, ${name}` })).toBeVisible({ timeout: 15_000 });
  return { page, problems };
}

async function save(page: Page, name: string, path: string) {
  if (capture) {
    const response = await page.request.get(path);
    expect(response.ok()).toBe(true);
    writeFileSync(resolve(FIXTURES, `${name}.json`), JSON.stringify(await response.json(), null, 2) + "\n", "utf-8");
  }
}

/** A queue row with both texts (e.g. the section and the artifact). */
const queueRow = (page: Page, section: string, artifact: string) =>
  page.locator("tbody tr", { hasText: section }).filter({ hasText: artifact }).first();

test("the README's rows are in the demo document, verbatim", () => {
  const document = readFileSync(DOCUMENT, "utf-8").replaceAll("\r\n", "\n");
  const rows = demoRows();
  expect(rows.map((row) => row.section)).toEqual(["Regulation 14(5)", "Regulation 14(6)"]);
  for (const row of rows) {
    expect(document).toContain(`${row.section}\n${row.text}\n`);
  }
});

test("the demo script, step by step", async ({ browser }) => {
  test.setTimeout(240_000);
  const a = await person(browser, "reviewer.a@regbridge.local", "Synthetic Reviewer A");
  const b = await person(browser, "reviewer.b@regbridge.local", "Synthetic Reviewer B");

  await test.step("1. The AI suggests (Reviewer A)", async () => {
    await expect(a.page.getByRole("table", { name: "AI suggestions per model version" })).toBeVisible();
    await expect(a.page.getByTestId("median-review-time")).toContainText("Not enough timed decisions yet (n = 0)");
    await a.page.goto("/queue?view=pending");
    const conflict = queueRow(a.page, "Regulation 11(3)", "CGL-G02 v1");
    await conflict.getByText("Conflict", { exact: true }).hover();
    await expect(a.page.locator("[data-term-popover]")).toContainText("15 days vs 14 days");
    await conflict.getByRole("link", { name: "Regulation 11(3)" }).click();
    await expect(a.page.locator("mark", { hasText: "15 days" })).toBeVisible();
    await expect(a.page.locator("mark", { hasText: "fourteen" })).toBeVisible();
    await a.page.getByRole("button", { name: "How to read this page" }).click();
    await expect(a.page.getByRole("dialog", { name: /^How to read this page/ })).toBeVisible();
    await a.page.keyboard.press("Escape");
  });

  await test.step("2. A human decides (Reviewer B)", async () => {
    await b.page.goto("/queue?view=pending");
    await queueRow(b.page, "Regulation 11(3)", "CGL-G02 v1").getByRole("button", { name: "Reject", exact: true }).click();
    let dialog = b.page.getByRole("dialog", { name: "Reject mapping" });
    await dialog.getByLabel(/^Reason/).fill("Addresses grievances but promises 15 days; the requirement says 14.");
    await dialog.getByRole("button", { name: "Reject", exact: true }).click();
    await expect(dialog).toBeHidden();

    await queueRow(b.page, "Regulation 14(5)", "CVP-G01 v1").getByRole("link", { name: "Regulation 14(5)" }).click();
    await expect(b.page.getByText("within thirty days", { exact: false }).first()).toBeVisible();
    await expect(b.page.getByText("Settle or reject within 30 days", { exact: false })).toBeVisible();
    await b.page.getByRole("button", { name: "Approve", exact: true }).click();
    dialog = b.page.getByRole("dialog", { name: "Approve mapping" });
    await dialog.getByLabel("Comment (optional)").fill("Settles within 30 days, as required.");
    await dialog.getByRole("button", { name: "Approve", exact: true }).click();
    await expect(b.page.getByText("Approved by Synthetic Reviewer B with comment")).toBeVisible();
    // Reviewer A has no Administration in the menu (admins only)
    await expect(a.page.getByRole("link", { name: "Administration" })).toHaveCount(0);
  });

  await test.step("3. The coverage report shows the gaps (Reviewer B)", async () => {
    await b.page.goto("/coverage");
    await expect(b.page.getByRole("button", { name: "Regulation 14(5), SYN-CVP: Covered" })).toBeVisible({ timeout: 15_000 });
    await b.page.getByRole("button", { name: "Regulation 17(1), SYN-CGL: Uncovered" }).click();
    let dialog = b.page.getByRole("dialog", { name: "Coverage cell" });
    await expect(dialog.getByRole("button", { name: "Propose not applicable" })).toBeVisible();
    await b.page.keyboard.press("Escape");
    await b.page.getByRole("button", { name: /^Para 3\.2, SYN-CGL: Not applicable/ }).click();
    dialog = b.page.getByRole("dialog", { name: "Coverage cell" });
    await expect(dialog.getByText("Not applicable (confirmed)")).toBeVisible();
    await b.page.keyboard.press("Escape");
  });

  let importId = "";
  await test.step("4. The regulator amends a rule (Reviewer A, then Reviewer B)", async () => {
    await a.page.goto("/imports");
    await a.page.getByRole("link", { name: "New import" }).click();
    await a.page.locator('input[type="file"]').setInputFiles(DOCUMENT);
    await a.page.getByLabel("Source URL").fill("https://regulator.example.invalid/regulations/2026/ppi-amendment.txt");
    await a.page.getByLabel("Retrieved on").fill("2026-10-20");
    await a.page.getByRole("button", { name: "Upload", exact: true }).click();
    await expect(a.page.getByText("Stored:")).toBeVisible();
    await a.page.getByRole("combobox", { name: "Regulation it amends" }).click();
    await a.page.getByRole("option", { name: /^SYN-IRA\/REG\/2025\/03/ }).click();
    for (const [index, row] of demoRows().entries()) {
      if (index > 0) {
        await a.page.getByRole("button", { name: "Add a section" }).click();
      }
      await a.page.getByLabel(`Section ${index + 1}`, { exact: true }).fill(row.section);
      await a.page.getByLabel(`Verbatim text ${index + 1}`, { exact: true }).fill(row.text);
    }
    await a.page.getByRole("button", { name: "Create import" }).click();
    await a.page.waitForURL(/\/imports\/[0-9a-f-]{36}$/);
    importId = a.page.url().split("/").pop()!;
    await expect(a.page.getByText("1 changed")).toBeVisible();
    await expect(a.page.getByText("1 new")).toBeVisible();
    await expect(a.page.locator("del", { hasText: "thirty" })).toBeVisible();
    await expect(a.page.locator("ins", { hasText: "twenty-one" })).toBeVisible();
    // the approval Reviewer B just made is the one to reassess
    await expect(a.page.getByText("1 approved mapping(s)", { exact: false })).toBeVisible();
    await save(a.page, "import-pending", `/api/imports/${importId}`);
    await save(a.page, "imports", "/api/imports?size=100&sort=createdAt,desc");
    const confirm = a.page.getByRole("button", { name: "Confirm", exact: true });
    await expect(confirm).toHaveAttribute("aria-disabled", "true");
    await confirm.hover();
    await expect(a.page.getByRole("tooltip")).toContainText("a different reviewer must confirm or reject it");

    await b.page.goto("/imports");
    await b.page.locator("tbody tr", { hasText: "pending" }).getByRole("link").first().click();
    await b.page.getByRole("button", { name: "Confirm", exact: true }).click();
    const dialog = b.page.getByRole("dialog", { name: "Confirm import" });
    await dialog.getByRole("button", { name: "Confirm import" }).click();
    await expect(dialog).toBeHidden();
    await expect(b.page.getByText("confirmed", { exact: true }).first()).toBeVisible();
    await save(b.page, "import-confirmed", `/api/imports/${importId}`);
    await save(b.page, "import-history", `/api/imports/${importId}/history`);
  });

  await test.step("5. Change impacts and carry forward (Reviewer A, then Reviewer B)", async () => {
    await a.page.goto("/impacts");
    const item = a.page.locator(".mantine-Card-root", { hasText: "Decided on the old version: Regulation 14(5) with CVP-G01 v1" }).first();
    await expect(item).toContainText("Overdue");
    await expect(item).toContainText("approved");
    await expect(item.locator("del", { hasText: "thirty" })).toBeVisible();
    await item.getByRole("button", { name: "Carry forward" }).click();
    const dialog = a.page.getByRole("dialog", { name: "Carry forward" });
    await dialog.getByLabel("Note (optional)").fill("Wording changed to 21 days: check the guideline.");
    await dialog.getByRole("button", { name: "Carry forward" }).click();
    await dialog.getByRole("link", { name: "the new pending mapping" }).click();
    const approve = a.page.getByRole("button", { name: "Approve", exact: true });
    await expect(approve).toHaveAttribute("aria-disabled", "true"); // Reviewer A created it: maker-checker

    await b.page.goto("/queue?view=pending");
    const carried = queueRow(b.page, "Regulation 14(5)", "CVP-G01 v1");
    await expect(carried).toContainText("carried forward");
    await carried.getByRole("link", { name: "Regulation 14(5)" }).click();
    await expect(b.page.getByText("within twenty-one days", { exact: false }).first()).toBeVisible();
    await b.page.getByRole("button", { name: "Reject", exact: true }).click();
    const reject = b.page.getByRole("dialog", { name: "Reject mapping" });
    await reject.getByLabel(/^Reason/).fill("The guideline still allows 30 days; the amendment requires 21.");
    await reject.getByRole("button", { name: "Reject", exact: true }).click();
    await expect(reject).toBeHidden();
    await b.page.goto("/coverage");
    await expect(b.page.getByRole("button", { name: "Regulation 14(5), SYN-CVP: Uncovered" })).toBeVisible({ timeout: 15_000 });
  });

  await test.step("6. Does the AI learn? (either reviewer)", async () => {
    await b.page.goto("/ai-runs");
    const versions = b.page.getByRole("table", { name: "Per model version" });
    await expect(versions).toContainText("% (");
    // the first-look figures: with a handful of decisions, no percentage that looks meaningful
    await expect(versions).toContainText("Not enough decisions yet (n = 0)");
    await expect(versions).toContainText("Not enough timed decisions yet");
    await expect(b.page.getByTestId("miss-rate")).toContainText("Not enough decisions yet");
    await b.page.getByRole("table", { name: "Runs" }).getByRole("link").first().click();
    await expect(b.page.getByRole("table", { name: "Suggestions of this run" })).toBeVisible();
    await b.page.goto("/ai-evidence");
    await expect(b.page.getByRole("heading", { name: "AI learning evidence" })).toBeVisible();
  });

  expect(a.problems).toEqual([]);
  expect(b.problems).toEqual([]);
});
