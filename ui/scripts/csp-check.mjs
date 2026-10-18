// Manual-check helper (not part of the tests): drives an installed Edge or Chrome against a running backend that
// serves the built UI, logs in, opens Swagger UI and lists every Content-Security-Policy violation. Changes no data
// (the one POST it sends is refused by validation).
//   node scripts/csp-check.mjs [baseUrl] [email]     (password: REGBRIDGE_CHECK_PASSWORD, default the demo one)
import { chromium } from "@playwright/test";

const base = process.argv[2] ?? "http://localhost:8080";
const email = process.argv[3] ?? "reviewer.a@regbridge.local";
const password = process.env.REGBRIDGE_CHECK_PASSWORD ?? "RegBridge-Demo-2026";
const channel = process.env.REGBRIDGE_CHECK_BROWSER ?? "msedge";

const browser = await chromium.launch({ channel });
const page = await (await browser.newContext()).newPage();
const violations = [];
await page.addInitScript(() => {
  document.addEventListener("securitypolicyviolation", (event) => {
    window.__csp = window.__csp ?? [];
    window.__csp.push(`${event.violatedDirective}: ${event.blockedURI || "inline"} (${event.sourceFile}:${event.lineNumber})`);
  });
});
page.on("console", (message) => {
  const text = message.text();
  if (message.type() === "error" && (text.includes("Content Security Policy") || text.includes("Refused to"))) {
    violations.push(`console: ${message.text()}`);
  }
});
const collect = async (where) => {
  for (const v of (await page.evaluate(() => window.__csp ?? []))) {
    violations.push(`${where}: ${v}`);
  }
};

const results = [];
await page.goto(base + "/");
await page.getByLabel("Email").waitFor();
results.push("login page shown at /");
await page.getByLabel("Email").fill(email);
await page.locator('input[type="password"]').fill(password);
await page.getByRole("button", { name: "Log in" }).click();
await page.getByText(/Welcome,/).waitFor({ timeout: 15000 });
results.push(`logged in: ${await page.getByRole("heading", { level: 2 }).textContent()}`);
await page.screenshot({ path: "test-results/csp-check-home.png", fullPage: true });
await collect("ui");

await page.goto(base + "/swagger-ui.html");
await page.locator(".opblock").first().waitFor({ timeout: 20000 });
results.push(`swagger ui: ${await page.locator(".opblock").count()} operations rendered`);

// a GET through Swagger UI (session cookie)
const me = page.locator(".opblock-get", { hasText: "/api/auth/me" }).first();
await me.locator(".opblock-summary").click();
await me.getByRole("button", { name: "Try it out" }).click();
await me.getByRole("button", { name: "Execute" }).click();
const meStatus = await me.locator(".live-responses-table tbody .response-col_status").first().textContent({ timeout: 15000 });
results.push(`swagger GET /api/auth/me -> ${meStatus?.trim()}`);

// a POST through Swagger UI: the CSRF header must be sent (400 from validation, not 403 csrf-invalid)
const create = page.locator(".opblock-post", { hasText: "/api/mappings" }).filter({ hasNotText: "{id}" }).first();
await create.locator(".opblock-summary").click();
await create.getByRole("button", { name: "Try it out" }).click();
await create.locator("textarea.body-param__text").fill("{}");
await create.getByRole("button", { name: "Execute" }).click();
const createStatus = await create.locator(".live-responses-table tbody .response-col_status").first().textContent({ timeout: 15000 });
const createBody = await create.locator(".live-responses-table .response-col_description pre").first().textContent();
const problemType = (createBody ?? "").split('"').find((part) => part.startsWith("urn:regbridge:problem:")) ?? "";
results.push(`swagger POST /api/mappings {} -> ${createStatus?.trim()} ${problemType}`);
await page.screenshot({ path: "test-results/csp-check-swagger.png", fullPage: false });
await collect("swagger");

await browser.close();
console.log(results.join("\n"));
console.log(violations.length ? `CSP violations (${violations.length}):\n` + violations.join("\n") : "CSP violations: none");
