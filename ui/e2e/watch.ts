import type { Page } from "@playwright/test";

/** Collects CSP violations and page errors; the test fails if any were seen. */
export async function watch(page: Page): Promise<string[]> {
  const problems: string[] = [];
  await page.addInitScript(() => {
    document.addEventListener("securitypolicyviolation", (event) => {
      console.error(`CSP violation: ${event.violatedDirective} ${event.blockedURI || "inline"}`);
    });
  });
  page.on("console", (message) => {
    const text = message.text();
    if (message.type() === "error" && (text.startsWith("CSP violation") || text.includes("Content Security Policy"))) {
      problems.push(text);
    }
  });
  page.on("pageerror", (error) => problems.push(`page error: ${error.message}`));
  return problems;
}
