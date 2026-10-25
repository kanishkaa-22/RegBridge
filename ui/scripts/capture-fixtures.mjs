// Captures real API responses from a running backend on regbridge_dev (synthetic data only) into
// src/test/fixtures/, so the component tests' fake backend (MSW) answers with the real shape, not a hand-made guess.
// Run after an API change (the fixture test then checks every fixture against openapi.json):
//   node scripts/capture-fixtures.mjs [baseUrl]
// Logs in as the synthetic viewer (demo password) and only reads; then as the synthetic admin (seeder), again only
// reads, for the administration page.
import { mkdirSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const base = process.argv[2] ?? "http://localhost:8080";
const out = resolve(dirname(fileURLToPath(import.meta.url)), "..", "src", "test", "fixtures");
const cookies = new Map();

function remember(response) {
  for (const header of response.headers.getSetCookie()) {
    const [pair] = header.split(";");
    const at = pair.indexOf("=");
    const name = pair.slice(0, at);
    const value = pair.slice(at + 1);
    if (value) {
      cookies.set(name, value);
    } else {
      cookies.delete(name);
    }
  }
}

async function call(method, path, body) {
  const headers = { Cookie: [...cookies].map(([k, v]) => `${k}=${v}`).join("; ") };
  if (method !== "GET") {
    headers["X-XSRF-TOKEN"] = cookies.get("XSRF-TOKEN");
    headers["Content-Type"] = "application/json";
  }
  const response = await fetch(base + path, { method, headers, body: body && JSON.stringify(body), redirect: "manual" });
  remember(response);
  if (!response.ok) {
    throw new Error(`${method} ${path}: HTTP ${response.status} ${await response.text()}`);
  }
  return response.status === 204 ? null : response.json();
}

function save(name, data) {
  writeFileSync(resolve(out, name + ".json"), JSON.stringify(data, null, 2) + "\n", "utf-8");
  console.log(`saved ${name}.json`);
}

mkdirSync(out, { recursive: true });
await call("GET", "/api/auth/csrf");
await call("POST", "/api/auth/login", { email: "viewer@regbridge.local", password: "RegBridge-Demo-2026" });

const pending = await call("GET", "/api/mappings?status=pending&size=100&sort=createdAt,asc");
save("mappings-pending", pending);
save("mappings-approved", await call("GET", "/api/mappings?status=approved&size=100&sort=reviewedAt,desc"));
// the seed's conflict pair (CGL-G02, number_mismatch), else the first pending mapping
const conflict = pending.items.find((m) => m.flags.some((f) => f.startsWith("number_mismatch"))) ?? pending.items[0];
save("mapping-conflict", await call("GET", `/api/mappings/${conflict.id}`));
save("mapping-conflict-history", await call("GET", `/api/mappings/${conflict.id}/history`));
save("artifact-conflict", await call("GET", `/api/artifacts/${conflict.artifact.id}`));
// a decided mapping's history (with changes)
const approved = (await call("GET", "/api/mappings?status=approved&size=1")).items[0];
if (approved) {
  save("mapping-approved-history", await call("GET", `/api/mappings/${approved.id}/history`));
}
save("coverage-summary", await call("GET", "/api/coverage/summary"));
save("coverage-cells", await call("GET", "/api/coverage?size=100"));
save("impacts-summary", await call("GET", "/api/impacts/summary"));
save("impacts", await call("GET", "/api/impacts?size=100"));
const runs = await call("GET", "/api/suggestion-runs?size=100");
save("suggestion-runs", runs);
if (runs.items[0]) {
  save("suggestion-run-detail", await call("GET", `/api/suggestion-runs/${runs.items[0].id}`));
}
save("products", await call("GET", "/api/products?size=100"));
save("ai-metrics", await call("GET", "/api/ai-metrics"));
save("environment", await call("GET", "/api/environment"));
// requirements and applicability: the list, a reworded requirement (two wordings: the seed's 11(3)), regulations
const requirements = await call("GET", "/api/requirements?size=100&sort=citation,asc&sort=section,asc");
save("requirements", requirements);
const allWordings = await call("GET", "/api/requirements?current=false&size=100");
const reworded = allWordings.items.find((r) => !r.current);
const newest = requirements.items.find((r) => r.regulationId === reworded?.regulationId && r.section === reworded?.section)
  ?? requirements.items[0];
save("requirement-reworded", await call("GET", `/api/requirements/${newest.id}`));
save("regulations", await call("GET", "/api/regulations?size=100&sort=citation,asc"));
const applicability = await call("GET", "/api/applicability?size=100&sort=createdAt,asc");
save("applicability", applicability);
if (applicability.items[0]) {
  save("applicability-history", await call("GET", `/api/applicability/${applicability.items[0].id}/history`));
}
await call("POST", "/api/auth/logout");

// administration: the seed's users (incl. inactive Reviewer C and the AI service account), the keys, a history
cookies.clear();
await call("GET", "/api/auth/csrf");
await call("POST", "/api/auth/login", { email: "seed-bot@regbridge.local", password: "RegBridge-Demo-2026" });
const users = await call("GET", "/api/admin/users?size=100&sort=email,asc");
save("admin-users", users);
save("admin-service-accounts", await call("GET", "/api/admin/users?role=service&size=100&sort=email,asc"));
save("admin-api-keys", await call("GET", "/api/admin/api-keys?size=100&sort=createdAt,desc"));
const reviewerA = users.items.find((u) => u.email === "reviewer.a@regbridge.local") ?? users.items[0];
save("admin-user-history", await call("GET", `/api/admin/users/${reviewerA.id}/history`));
await call("POST", "/api/auth/logout");
