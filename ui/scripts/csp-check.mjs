// CSP check of every screen (run before each UI commit): drives an installed Edge or Chrome against a running
// backend that serves the built UI (npm run build:backend, then start the backend), visits every screen, opens the
// menus, dialogs and tooltips (dialogs are cancelled: no data changes), and lists every Content-Security-Policy
// violation with the screen it happened on, and any page that crashed. Exit code 1 if there is any.
//   node scripts/csp-check.mjs [baseUrl] [email]     (password: REGBRIDGE_CHECK_PASSWORD, default the demo one)
import { chromium } from "@playwright/test";

const base = process.argv[2] ?? "http://localhost:8080";
const email = process.argv[3] ?? "reviewer.a@regbridge.local";
const password = process.env.REGBRIDGE_CHECK_PASSWORD ?? "RegBridge-Demo-2026";
const channel = process.env.REGBRIDGE_CHECK_BROWSER ?? "msedge";

const browser = await chromium.launch({ channel });
const page = await (await browser.newContext()).newPage();
const violations = [];
const crashes = [];
const visited = [];
let screen = "start";
// a dialog, drawer or modal (aria-modal), not a term's definition popover (role dialog too)
const modal = () => page.locator('[role="dialog"][aria-modal="true"]');

await page.addInitScript(() => {
  document.addEventListener("securitypolicyviolation", (event) => {
    window.__csp = window.__csp ?? [];
    window.__csp.push(`${event.violatedDirective}: ${event.blockedURI || "inline"} (${event.sourceFile}:${event.lineNumber})`);
  });
});
page.on("pageerror", (error) => crashes.push(`[${screen}] ${error.message}`));
// any failed request is a page error, except the one answer the steps expect: "nobody logged in" before the login
const EXPECTED_FAILURES = [{ status: 401, method: "GET", path: "/api/auth/me", before: "home" }];
page.on("response", (response) => {
  if (response.status() < 400) {
    return;
  }
  const request = response.request();
  const path = new URL(response.url()).pathname;
  const expected = EXPECTED_FAILURES.some((e) => e.status === response.status() && e.method === request.method()
    && e.path === path && !visited.includes(e.before));
  if (!expected) {
    crashes.push(`[${screen}] HTTP ${response.status()} ${request.method()} ${path}`);
  }
});
page.on("console", (message) => {
  const text = message.text();
  if (message.type() === "error" && text.startsWith("UI error")) {
    crashes.push(`[${screen}] the page crashed: ${text.slice(0, 200)}`); // logged by the error page
  }
  if (message.type() === "error" && (text.includes("Content Security Policy") || text.includes("Refused to"))) {
    violations.push(`[${screen}] console: ${text}`);
  }
});

/** Collects the violations recorded on the current document so far (and clears them). */
async function collect() {
  const recorded = await page.evaluate(() => {
    const list = window.__csp ?? [];
    window.__csp = [];
    return list;
  });
  for (const v of recorded) {
    violations.push(`[${screen}] ${v}`);
  }
}

async function step(name, action) {
  await collect();
  screen = name;
  await action();
  await page.waitForTimeout(300);
  await collect();
  if (await page.getByText("This page could not be shown").count()) {
    crashes.push(`[${name}] the error page is shown`);
  }
  visited.push(name);
  // a picture of every screen, for a look by eye (test-results/ is git-ignored)
  const file = name.split("").map((c) => (c.toLowerCase() !== c.toUpperCase() || (c >= "0" && c <= "9") ? c : "-")).join("");
  await page.screenshot({ path: `test-results/screens/${visited.length.toString().padStart(2, "0")}-${file}.png`, fullPage: true });
}

await step("login page", async () => {
  await page.goto(base + "/");
  await page.getByLabel("Email").waitFor();
});
await step("home", async () => {
  await page.getByLabel("Email").fill(email);
  await page.locator('input[type="password"]').fill(password);
  await page.getByRole("button", { name: "Log in" }).click();
  await page.getByText(/Welcome,/).waitFor({ timeout: 15000 });
});
await step("first-visit hint dismissed", async () => {
  await page.getByText("Hover any underlined term for its meaning").waitFor();
  await page.getByRole("button", { name: "Dismiss the hint" }).click();
  await page.getByText("Hover any underlined term for its meaning").waitFor({ state: "detached" });
});
await step("user menu", async () => {
  await page.getByRole("button", { name: /Synthetic|Reviewer|Admin|Viewer/ }).first().click();
  await page.getByRole("menuitem", { name: "Log out" }).waitFor();
  await page.keyboard.press("Escape");
});
await step("queue (opens on the audit sample only if it has items)", async () => {
  await page.goto(`${base}/queue`);
  await page.getByRole("heading", { name: "Review queue" }).waitFor();
  await page.waitForLoadState("networkidle");
  const selected = await page.getByRole("tab", { selected: true }).textContent();
  visited.push(`  (opened on: ${selected})`);
});
for (const view of ["audit", "pending", "approved", "rejected"]) {
  await step(`queue: ${view}`, async () => {
    await page.goto(`${base}/queue?view=${view}`);
    await page.getByRole("heading", { name: "Review queue" }).waitFor();
    await page.waitForLoadState("networkidle");
  });
}
await step("queue: sort menu", async () => {
  await page.goto(`${base}/queue?view=pending`);
  await page.getByRole("combobox", { name: "Sort" }).click();
  await page.getByRole("option", { name: "Most uncertain first" }).click();
  await page.waitForLoadState("networkidle");
});
await step("queue: guide drawer closed", async () => {
  await page.getByRole("button", { name: "How to read this page" }).waitFor();
  if (await page.getByRole("dialog", { name: /^How to read this page/ }).count()) {
    throw new Error("the guide drawer opened by itself");
  }
});
await step("queue: definition open (hover on a flag badge)", async () => {
  const badge = page.locator("table [data-guide-entry$=' flag']").first();
  const term = (await badge.count()) ? badge : page.locator("table [data-guide-entry]").first();
  await term.hover();
  await page.locator("[data-term-popover]").waitFor();
});
await step("queue: definition open (keyboard focus on a header's icon)", async () => {
  await page.mouse.move(0, 0);
  await page.locator("[data-term-popover]").waitFor({ state: "detached" });
  await page.getByRole("button", { name: 'What "AI" means' }).focus();
  await page.locator('[data-term-popover="AI"]').waitFor();
});
await step("queue: guide drawer open at an entry (More...)", async () => {
  await page.locator('[data-term-popover="AI"]').getByRole("button", { name: "More…" }).click();
  await page.getByRole("dialog", { name: /^How to read this page/ }).waitFor();
  await page.locator("[data-focused]").waitFor();
});
await step("queue: guide drawer closed again", async () => {
  await page.keyboard.press("Escape");
  await page.getByRole("dialog", { name: /^How to read this page/ }).waitFor({ state: "detached" });
});
const approve = page.getByRole("button", { name: "Approve", exact: true }).first();
if (await approve.isEnabled().catch(() => false)) {
  await step("approve dialog (cancelled)", async () => {
    await approve.click();
    await modal().waitFor();
    await page.getByRole("button", { name: "Cancel" }).click();
  });
  await step("reject dialog (cancelled)", async () => {
    await page.getByRole("button", { name: "Reject", exact: true }).first().click();
    await modal().waitFor();
    await page.getByRole("button", { name: "Cancel" }).click();
  });
}
// a mapping with a conflict flag (any status), else the first mapping
let detail = null;
for (const view of ["pending", "rejected", "approved"]) {
  await page.goto(`${base}/queue?view=${view}`);
  await page.waitForLoadState("networkidle");
  const row = page.locator("tbody tr", { has: page.getByText("Conflict", { exact: true }) }).first();
  if (await row.count()) {
    detail = await row.locator("a").first().getAttribute("href");
    break;
  }
}
detail ??= await page.locator("tbody tr a").first().getAttribute("href");
await step(`mapping detail ${detail}`, async () => {
  await page.goto(base + detail);
  await page.getByRole("heading", { name: "History" }).waitFor({ timeout: 15000 });
  await page.waitForLoadState("networkidle");
  const marks = await page.locator("mark").count();
  visited.push(`  (marked conflicting figures: ${marks})`);
});
await step("dashboard (all cards loaded)", async () => {
  await page.goto(base + "/");
  await page.getByRole("table", { name: "AI suggestions per model version" }).waitFor({ timeout: 15000 });
  await page.waitForLoadState("networkidle");
});
await step("queue: pending applicability proposals", async () => {
  await page.goto(`${base}/queue?view=applicability`);
  await page.getByRole("tab", { name: /Pending applicability proposals/ }).waitFor();
  await page.waitForLoadState("networkidle");
});
await step("requirements", async () => {
  await page.goto(base + "/requirements");
  await page.getByRole("table", { name: "Requirements" }).waitFor({ timeout: 15000 });
});
await step("requirements: search", async () => {
  await page.getByLabel("Search the verbatim text").fill("grievance");
  await page.getByRole("button", { name: "Search", exact: true }).click();
  await page.waitForLoadState("networkidle");
});
await step("requirement detail (a reworded one: version history with a word diff)", async () => {
  await page.goto(base + "/requirements?all=true");
  await page.getByRole("table", { name: "Requirements" }).waitFor({ timeout: 15000 });
  const superseded = page.locator("tbody tr", { hasText: "superseded" }).first();
  await superseded.locator("a").first().click();
  await page.getByRole("table", { name: "Applicability" }).waitFor({ timeout: 15000 });
  await page.waitForLoadState("networkidle");
  visited.push(`  (word diff parts: ${await page.locator("del, ins").count()})`);
});
// a current wording (an older one can't get a new proposal: its button explains why instead)
await page.goto(base + "/requirements");
await page.getByRole("table", { name: "Requirements" }).locator("tbody a").first().click();
await page.getByRole("table", { name: "Applicability" }).waitFor({ timeout: 15000 });
const propose = page.getByRole("button", { name: "Propose not applicable", disabled: false }).first();
if (await propose.count()) {
  await step("propose not applicable dialog (cancelled)", async () => {
    await propose.click();
    await modal().waitFor();
    await page.getByRole("button", { name: "Cancel" }).click();
  });
}
await step("imports", async () => {
  await page.goto(base + "/imports");
  await page.getByRole("heading", { name: "Regulation imports" }).waitFor();
  await page.waitForLoadState("networkidle");
});
await step("new import (nothing uploaded)", async () => {
  await page.goto(base + "/imports/new");
  await page.getByText("1. The regulation document").waitFor();
});
// an import's preview is checked under the CSP by the end-to-end import demo (e2e/demo-story.e2e.ts): regbridge_dev
// has no import, and creating one would change it
await step("coverage matrix", async () => {
  await page.goto(base + "/coverage");
  await page.getByRole("table", { name: "Coverage matrix" }).waitFor({ timeout: 15000 });
});
await step("coverage: guide drawer and a legend definition", async () => {
  await page.locator('[data-guide-entry="Covered"]').first().hover();
  await page.locator('[data-term-popover="Covered"]').waitFor();
  await page.mouse.move(0, 0);
  await page.getByRole("button", { name: "How to read this page" }).click();
  await page.getByRole("dialog", { name: /^How to read this page/ }).waitFor();
  await page.keyboard.press("Escape");
});
await step("coverage cell dialog", async () => {
  // a cell in the body (a real button: the citations are defined terms, which have the button role too)
  await page.getByRole("table", { name: "Coverage matrix" }).locator("tbody button").first().click();
  await modal().waitFor();
  await page.keyboard.press("Escape");
});
await step("change impacts", async () => {
  await page.goto(base + "/impacts");
  await page.getByText("Decided on the old version:").first().waitFor({ timeout: 15000 });
});
const carry = page.getByRole("button", { name: "Carry forward" }).first();
if (await carry.count()) {
  await step("carry forward dialog (cancelled)", async () => {
    await carry.click();
    await modal().waitFor();
    await page.getByRole("button", { name: "Cancel" }).click();
  });
}
await step("change impacts: resolved", async () => {
  await page.goto(base + "/impacts?state=resolved");
  await page.waitForLoadState("networkidle");
});
await step("AI learning evidence (a section opened)", async () => {
  await page.goto(base + "/ai-evidence");
  await page.getByText("Every round").first().click();
  await page.waitForTimeout(200);
});
await step("AI runs", async () => {
  await page.goto(base + "/ai-runs");
  await page.getByRole("table", { name: "Runs" }).waitFor({ timeout: 15000 });
  await page.waitForLoadState("networkidle");
});
await step("AI run detail", async () => {
  await page.getByRole("table", { name: "Runs" }).getByRole("link").first().click();
  await page.getByRole("table", { name: "Suggestions of this run" }).waitFor({ timeout: 15000 });
  await page.waitForLoadState("networkidle");
});
await step("change password page", async () => {
  await page.goto(base + "/change-password");
  await page.getByRole("button", { name: "Change password" }).waitFor();
});
// administration, as the seed admin (reads only; every dialog is cancelled, nothing changes)
const adminEmail = process.env.REGBRIDGE_CHECK_ADMIN ?? "seed-bot@regbridge.local";
await step("log in as admin", async () => {
  await page.goto(base + "/");
  await page.getByRole("button", { name: /Synthetic|Reviewer|Admin|Viewer/ }).first().click();
  await page.getByRole("menuitem", { name: "Log out" }).click();
  await page.getByLabel("Email").fill(adminEmail);
  await page.locator('input[type="password"]').fill(password);
  await page.getByRole("button", { name: "Log in" }).click();
  await page.getByText(/Welcome,/).waitFor({ timeout: 15000 });
});
await step("admin: users", async () => {
  await page.goto(base + "/admin");
  await page.getByRole("table", { name: "Users" }).waitFor({ timeout: 15000 });
  await page.waitForLoadState("networkidle");
});
await step("admin: a status definition", async () => {
  await page.locator('[data-guide-entry="Active badge"]').first().hover();
  await page.locator('[data-term-popover="Active badge"]').waitFor();
  await page.mouse.move(0, 0);
});
await step("admin: own row, a not-allowed button explains itself on keyboard focus", async () => {
  const own = page.locator("tr", { hasText: adminEmail });
  await own.getByRole("button", { name: "Deactivate" }).focus();
  await page.getByRole("tooltip").filter({ hasText: "You can't deactivate yourself" }).waitFor();
  await page.keyboard.press("Tab");
});
await step("admin: create user dialog (cancelled)", async () => {
  await page.getByRole("button", { name: "Create user" }).click();
  await modal().waitFor();
  await page.getByRole("button", { name: "Cancel" }).click();
});
await step("admin: change role dialog (cancelled)", async () => {
  // a person's row (a service account's role is fixed, its button disabled)
  await page.locator("tr", { hasText: "reviewer.a@regbridge.local" }).getByRole("button", { name: "Change role" }).click();
  await modal().waitFor();
  await page.getByRole("button", { name: "Cancel" }).click();
});
await step("admin: a user's history", async () => {
  await page.getByRole("button", { name: "History" }).first().click();
  await modal().waitFor();
  await page.locator(".mantine-Timeline-root").waitFor({ timeout: 15000 });
  await page.keyboard.press("Escape");
});
await step("admin: guide drawer", async () => {
  await page.getByRole("button", { name: "How to read this page" }).click();
  await page.getByRole("dialog", { name: /^How to read this page/ }).waitFor();
  await page.keyboard.press("Escape");
});
await step("admin: service accounts", async () => {
  await page.goto(base + "/admin?tab=service");
  await page.getByRole("table", { name: "API keys" }).first().waitFor({ timeout: 15000 });
});
const createKey = page.getByRole("button", { name: "Create API key" }).first();
if (await createKey.isEnabled().catch(() => false)) {
  await step("admin: create API key dialog (cancelled)", async () => {
    await createKey.click();
    await modal().waitFor();
    await page.getByRole("button", { name: "Cancel" }).click();
  });
}
await step("admin: revoke dialog (cancelled)", async () => {
  await page.getByRole("button", { name: "Revoke", exact: true }).first().click();
  await modal().waitFor();
  await page.getByRole("button", { name: "Cancel" }).click();
});
await step("swagger ui", async () => {
  await page.goto(base + "/swagger-ui.html");
  await page.locator(".opblock").first().waitFor({ timeout: 20000 });
  const get = page.locator(".opblock-get", { hasText: "/api/auth/me" }).first();
  await get.locator(".opblock-summary").click();
  await get.getByRole("button", { name: "Try it out" }).click();
  await get.getByRole("button", { name: "Execute" }).click();
  await get.locator(".live-responses-table tbody .response-col_status").first().waitFor({ timeout: 15000 });
});

await browser.close();
console.log("screens checked:\n  " + visited.join("\n  "));
console.log(violations.length ? `CSP violations (${violations.length}):\n` + violations.join("\n") : "CSP violations: none");
console.log(crashes.length ? `Page errors (${crashes.length}):\n` + crashes.join("\n") : "Page errors: none");
process.exit(violations.length || crashes.length ? 1 : 0);
