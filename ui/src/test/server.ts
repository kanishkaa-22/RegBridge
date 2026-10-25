import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import type { components } from "../api/schema";
import adminApiKeys from "./fixtures/admin-api-keys.json";
import aiMetrics from "./fixtures/ai-metrics.json";
import adminServiceAccounts from "./fixtures/admin-service-accounts.json";
import adminUserHistory from "./fixtures/admin-user-history.json";
import adminUsers from "./fixtures/admin-users.json";
import applicability from "./fixtures/applicability.json";
import applicabilityHistory from "./fixtures/applicability-history.json";
import coverageCells from "./fixtures/coverage-cells.json";
import coverageSummary from "./fixtures/coverage-summary.json";
import environment from "./fixtures/environment.json";
import importPending from "./fixtures/import-pending.json";
import imports from "./fixtures/imports.json";
import impacts from "./fixtures/impacts.json";
import impactsSummary from "./fixtures/impacts-summary.json";
import mappingsPending from "./fixtures/mappings-pending.json";
import products from "./fixtures/products.json";
import regulations from "./fixtures/regulations.json";
import requirementReworded from "./fixtures/requirement-reworded.json";
import requirements from "./fixtures/requirements.json";
import suggestionRunDetail from "./fixtures/suggestion-run-detail.json";
import suggestionRuns from "./fixtures/suggestion-runs.json";

export type Me = components["schemas"]["Me"];
export type Problem = components["schemas"]["ProblemDetail"];

export const REVIEWER: Me = {
  id: "17708d35-ebe2-5b24-afac-8dc575a1db47",
  email: "reviewer.a@regbridge.local",
  displayName: "Synthetic Reviewer A",
  role: "reviewer",
  synthetic: true,
  mustChangePassword: false,
  authenticatedBy: "session",
};

/** The seed's admin (the seeder), as in admin-users.json. */
export const ADMIN: Me = {
  id: "f5a49596-4f77-578e-9d9d-158562577479",
  email: "seed-bot@regbridge.local",
  displayName: "Synthetic data seeder",
  role: "admin",
  synthetic: true,
  mustChangePassword: false,
  authenticatedBy: "session",
};

export function problem(status: number, name: string, title: string, detail: string, extra = {}) {
  return HttpResponse.json({ type: `urn:regbridge:problem:${name}`, title, status, detail, ...extra } as Problem, {
    status,
    headers: { "Content-Type": "application/problem+json" },
  });
}

/** A fake backend with a session: who is logged in, and the CSRF cookie the page can read. */
export const backend = {
  user: null as Me | null,
  csrf: "token-1",
};

export const defaultHandlers = [
  http.get("/api/auth/csrf", () => {
    document.cookie = `XSRF-TOKEN=${backend.csrf}; path=/`;
    return HttpResponse.json({ headerName: "X-XSRF-TOKEN", token: backend.csrf });
  }),
  http.get("/api/auth/me", () =>
    backend.user
      ? HttpResponse.json(backend.user)
      : problem(401, "unauthenticated", "Authentication required", "Log in first."),
  ),
  // the read-only data every page may ask for: real captured responses (fixtures.test.ts checks their shape)
  http.get("/api/coverage/summary", () => HttpResponse.json(coverageSummary)),
  http.get("/api/coverage", () => HttpResponse.json(coverageCells)),
  http.get("/api/impacts/summary", () => HttpResponse.json(impactsSummary)),
  http.get("/api/impacts", () => HttpResponse.json(impacts)),
  http.get("/api/products", () => HttpResponse.json(products)),
  http.get("/api/regulations", () => HttpResponse.json(regulations)),
  http.get("/api/requirements", () => HttpResponse.json(requirements)),
  http.get("/api/requirements/:id", () => HttpResponse.json(requirementReworded)),
  // the applicability list filtered like the server does (requirement, product, status)
  http.get("/api/applicability", ({ request }) => {
    const query = new URL(request.url).searchParams;
    const items = applicability.items.filter((d) =>
      (!query.get("requirementId") || d.requirement.id === query.get("requirementId"))
      && (!query.get("productId") || d.product.id === query.get("productId"))
      && (!query.get("status") || d.status === query.get("status")));
    return HttpResponse.json({ ...applicability, items, totalItems: items.length, totalPages: items.length ? 1 : 0 });
  }),
  http.get("/api/applicability/:id/history", () => HttpResponse.json(applicabilityHistory)),
  http.get("/api/imports", () => HttpResponse.json(imports)),
  http.get("/api/imports/:id", () => HttpResponse.json(importPending)),
  http.get("/api/suggestion-runs", () => HttpResponse.json(suggestionRuns)),
  http.get("/api/ai-metrics", () => HttpResponse.json(aiMetrics)),
  // as the server does it: only a logged-in person is told whether this is a single-operator environment
  http.get("/api/environment", () =>
    HttpResponse.json(backend.user ? environment : { ...environment, singleOperator: null })),
  http.get("/api/suggestion-runs/:id", () => HttpResponse.json(suggestionRunDetail)),
  http.get("/api/mappings", ({ request }) => {
    const query = new URL(request.url).searchParams;
    const empty = { ...mappingsPending, items: [], totalItems: 0, totalPages: 0 };
    return HttpResponse.json(query.get("status") === "pending" && !query.get("flag") ? mappingsPending : empty);
  }),
  // administration (admins only on the server; the tests log in as ADMIN to see it)
  http.get("/api/admin/users", ({ request }) =>
    HttpResponse.json(new URL(request.url).searchParams.get("role") === "service" ? adminServiceAccounts : adminUsers)),
  http.get("/api/admin/api-keys", () => HttpResponse.json(adminApiKeys)),
  http.get("/api/admin/users/:id/history", () => HttpResponse.json(adminUserHistory)),
  http.post("/api/auth/logout", () => {
    backend.user = null;
    return new HttpResponse(null, { status: 204 });
  }),
];

export const server = setupServer(...defaultHandlers);

export function resetBackend() {
  backend.user = null;
  backend.csrf = "token-1";
}
