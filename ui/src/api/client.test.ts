import { http, HttpResponse } from "msw";
import { afterEach, describe, expect, it, vi } from "vitest";
import { backend, problem, resetBackend, server } from "../test/server";
import { csrfToken, fetchClient, onSessionEnded } from "./client";

const MAPPING = "2baef2c1-dcb3-58c4-84e4-30fd14b16496";

describe("the API client", () => {
  afterEach(resetBackend);

  it("reads the CSRF token from the cookie", () => {
    expect(csrfToken()).toBeNull();
    document.cookie = "other=1; path=/";
    document.cookie = "XSRF-TOKEN=abc%3D; path=/";
    expect(csrfToken()).toBe("abc=");
  });

  it("sends the CSRF token on writes, not on reads", async () => {
    document.cookie = "XSRF-TOKEN=token-1; path=/";
    const headers: Record<string, string | null> = {};
    server.use(
      http.get("/api/products", ({ request }) => {
        headers.get = request.headers.get("X-XSRF-TOKEN");
        return HttpResponse.json({ items: [], page: 0, size: 20, totalItems: 0, totalPages: 0, hasNext: false, sort: [] });
      }),
      http.post(`/api/mappings/${MAPPING}/approve`, ({ request }) => {
        headers.post = request.headers.get("X-XSRF-TOKEN");
        return HttpResponse.json({});
      }),
    );
    await fetchClient.GET("/api/products", { params: { query: {} } });
    await fetchClient.POST("/api/mappings/{id}/approve", { params: { path: { id: MAPPING } }, body: { comment: null, reviewSeconds: null } });
    expect(headers).toEqual({ get: null, post: "token-1" });
  });

  it("retries a write once with a fresh token when the server says the token is stale", async () => {
    document.cookie = "XSRF-TOKEN=old; path=/";
    backend.csrf = "fresh";
    const tokens: (string | null)[] = [];
    server.use(
      http.post(`/api/mappings/${MAPPING}/approve`, async ({ request }) => {
        tokens.push(request.headers.get("X-XSRF-TOKEN"));
        const body = await request.json();
        expect(body).toEqual({ comment: "fine", reviewSeconds: null });
        return tokens.length === 1
          ? problem(403, "csrf-invalid", "CSRF token missing or invalid", "Send the token.")
          : HttpResponse.json({ id: MAPPING });
      }),
    );
    const { data, error } = await fetchClient.POST("/api/mappings/{id}/approve", {
      params: { path: { id: MAPPING } },
      body: { comment: "fine", reviewSeconds: null },
    });
    expect(error).toBeUndefined();
    expect(data).toEqual({ id: MAPPING });
    expect(tokens).toEqual(["old", "fresh"]);
  });

  it("retries only once", async () => {
    document.cookie = "XSRF-TOKEN=old; path=/";
    let calls = 0;
    server.use(
      http.post(`/api/mappings/${MAPPING}/approve`, () => {
        calls++;
        return problem(403, "csrf-invalid", "CSRF token missing or invalid", "Send the token.");
      }),
    );
    const { error } = await fetchClient.POST("/api/mappings/{id}/approve", {
      params: { path: { id: MAPPING } },
      body: { comment: null, reviewSeconds: null },
    });
    expect(calls).toBe(2);
    expect(error).toMatchObject({ type: "urn:regbridge:problem:csrf-invalid" });
  });

  it("reports an ended session, but not the expected 401 of 'who am I' when nobody is logged in", async () => {
    const listener = vi.fn();
    const stop = onSessionEnded(listener);
    server.use(
      http.get("/api/products", () => problem(401, "unauthenticated", "Authentication required", "Session ended.")),
    );
    await fetchClient.GET("/api/auth/me");
    expect(listener).not.toHaveBeenCalled();
    await fetchClient.GET("/api/products", { params: { query: {} } });
    expect(listener).toHaveBeenCalledWith("Session ended.");
    stop();
  });
});
