import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import type { components } from "../api/schema";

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
