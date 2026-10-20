import { readFileSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { expect, test, type Page } from "@playwright/test";
import { watch } from "./watch";

/**
 * The import demo of docs/demo/README.md, exactly as written, on the throwaway database: Reviewer A uploads the
 * fictitious amendment and enters its two sections; the preview shows one changed (with the word diff) and one new;
 * Reviewer A can't confirm their own import; Reviewer B confirms it; the new wording and the new section are current.
 * With REGBRIDGE_CAPTURE_FIXTURES=1 it saves the API's real answers as fixtures for the component tests (an import
 * can't be captured from regbridge_dev without changing it).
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

async function logIn(page: Page, email: string) {
  await page.goto("/");
  await page.getByLabel("Email").fill(email);
  await page.locator('input[type="password"]').fill(PASSWORD);
  await page.getByRole("button", { name: "Log in" }).click();
  await expect(page.getByText(/^Welcome,/)).toBeVisible({ timeout: 15_000 });
}

async function save(page: Page, name: string, path: string) {
  if (capture) {
    const response = await page.request.get(path);
    expect(response.ok()).toBe(true);
    writeFileSync(resolve(FIXTURES, `${name}.json`), JSON.stringify(await response.json(), null, 2) + "\n", "utf-8");
  }
}

test("the README's rows are in the demo document, verbatim", () => {
  const document = readFileSync(DOCUMENT, "utf-8").replaceAll("\r\n", "\n");
  const rows = demoRows();
  expect(rows.map((row) => row.section)).toEqual(["Regulation 14(5)", "Regulation 14(6)"]);
  for (const row of rows) {
    expect(document).toContain(`${row.section}\n${row.text}\n`);
  }
});

test("the import demo: upload, preview, maker-checker, confirmation by a second reviewer", async ({ page }) => {
  const problems = await watch(page);
  const rows = demoRows();
  await logIn(page, "reviewer.a@regbridge.local");
  await page.goto("/imports/new");
  await page.locator('input[type="file"]').setInputFiles(DOCUMENT);
  await page.getByLabel("Source URL").fill("https://regulator.example.invalid/regulations/2026/ppi-amendment.txt");
  await page.getByLabel("Retrieved on").fill("2026-10-20");
  await page.getByRole("button", { name: "Upload", exact: true }).click();
  await expect(page.getByText("Stored:")).toBeVisible();
  await expect(page.getByRole("link", { name: "Download" })).toHaveAttribute("href", /^\/api\/documents\/.+\/content$/);

  await page.getByRole("combobox", { name: "Regulation it amends" }).click();
  await page.getByRole("option", { name: /^SYN-IRA\/REG\/2025\/03/ }).click();
  for (const [index, row] of rows.entries()) {
    if (index > 0) {
      await page.getByRole("button", { name: "Add a section" }).click();
    }
    await page.getByLabel(`Section ${index + 1}`, { exact: true }).fill(row.section);
    await page.getByLabel(`Verbatim text ${index + 1}`, { exact: true }).fill(row.text);
  }
  await page.getByRole("button", { name: "Create import" }).click();
  await page.waitForURL(/\/imports\/[0-9a-f-]{36}$/);
  const id = page.url().split("/").pop()!;

  // the preview
  await expect(page.getByText("1 changed")).toBeVisible();
  await expect(page.getByText("1 new")).toBeVisible();
  await expect(page.locator("del", { hasText: "thirty" })).toBeVisible();
  await expect(page.locator("ins", { hasText: "twenty-one" })).toBeVisible();
  await save(page, "import-pending", `/api/imports/${id}`);
  await save(page, "imports", "/api/imports?size=100&sort=createdAt,desc");
  // maker-checker: the creator can't confirm, and is told why
  await expect(page.getByRole("button", { name: "Confirm", exact: true })).toHaveAttribute("aria-disabled", "true");

  await page.getByRole("button", { name: /Synthetic Reviewer A/ }).click();
  await page.getByRole("menuitem", { name: "Log out" }).click();
  await logIn(page, "reviewer.b@regbridge.local");
  await page.goto(`/imports/${id}`);
  await page.getByRole("button", { name: "Confirm", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Confirm import" });
  await dialog.getByRole("button", { name: "Confirm import" }).click();
  await expect(dialog).toBeHidden();
  await expect(page.getByText("confirmed", { exact: true }).first()).toBeVisible();
  await save(page, "import-confirmed", `/api/imports/${id}`);
  await save(page, "import-history", `/api/imports/${id}/history`);

  // the result: the new section is a current requirement, and 14(5) has two wordings
  await page.goto("/requirements?q=claimant");
  await expect(page.getByRole("link", { name: "Regulation 14(6)" })).toBeVisible();
  await page.goto(`/imports/${id}`);
  await page.getByRole("link", { name: "Regulation 14(5)" }).click();
  await expect(page.getByText("Wording 2", { exact: false })).toBeVisible();
  // no CSP violation and no page error on any screen of the import (upload, preview, dialogs, results)
  expect(problems).toEqual([]);
});
