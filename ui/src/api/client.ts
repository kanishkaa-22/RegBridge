import createFetchClient, { type Middleware } from "openapi-fetch";
import createQueryClient from "openapi-react-query";
import type { paths } from "./schema";
import { isProblem } from "./problem";

/**
 * The one way the UI talks to the backend: typed from the generated schema (src/api/schema.d.ts, from
 * openapi.json), same origin. Middleware adds the CSRF token to every write, retries a write once when the token
 * went stale, and reports an ended session.
 */

export const CSRF_COOKIE = "XSRF-TOKEN";
export const CSRF_HEADER = "X-XSRF-TOKEN";

/** The XSRF-TOKEN cookie's value (readable by the page on purpose), or null. */
export function csrfToken(): string | null {
  for (const part of document.cookie.split(";")) {
    const trimmed = part.trim();
    if (trimmed.startsWith(CSRF_COOKIE + "=")) {
      return decodeURIComponent(trimmed.slice(CSRF_COOKIE.length + 1));
    }
  }
  return null;
}

/** Makes sure the CSRF cookie exists (GET /api/auth/csrf sets it). */
export async function ensureCsrf(force = false): Promise<void> {
  if (!force && csrfToken()) {
    return;
  }
  await fetch("/api/auth/csrf", { credentials: "same-origin" });
}

/** Headers for a write sent without the typed client (e.g. logout, which Spring Security answers itself). */
export function csrfHeaders(): Record<string, string> {
  const token = csrfToken();
  return token ? { [CSRF_HEADER]: token } : {};
}

// ---------------- session events ----------------

type SessionListener = (detail: string | null) => void;
const sessionListeners = new Set<SessionListener>();

/** Called when a request comes back 401 although the user was logged in (session ended or timed out). */
export function onSessionEnded(listener: SessionListener): () => void {
  sessionListeners.add(listener);
  return () => sessionListeners.delete(listener);
}

/** Endpoints whose 401 is an expected answer, not an ended session. */
const EXPECTED_401 = ["/api/auth/me", "/api/auth/login"];

const isWrite = (method: string) => !["GET", "HEAD", "OPTIONS"].includes(method.toUpperCase());

const copies = new WeakMap<Request, Request>();
const retried = new WeakSet<Request>();

export const securityMiddleware: Middleware = {
  async onRequest({ request }) {
    if (isWrite(request.method)) {
      const token = csrfToken();
      if (token) {
        request.headers.set(CSRF_HEADER, token);
      }
      copies.set(request, request.clone());
    }
    return request;
  },
  async onResponse({ request, response }) {
    if (response.status === 401 && !EXPECTED_401.some((path) => new URL(request.url).pathname === path)) {
      const body = await response.clone().json().catch(() => null);
      const detail = isProblem(body) ? (body.detail ?? null) : null;
      sessionListeners.forEach((listener) => listener(detail));
      return response;
    }
    if (response.status === 403 && isWrite(request.method) && !retried.has(request)) {
      const body = await response.clone().json().catch(() => null);
      const copy = copies.get(request);
      if (isProblem(body) && body.type.endsWith(":csrf-invalid") && copy) {
        // the token changed (e.g. at login in another tab): fetch a fresh one and try once more
        await ensureCsrf(true);
        const token = csrfToken();
        if (token) {
          copy.headers.set(CSRF_HEADER, token);
        }
        retried.add(copy);
        return fetch(copy);
      }
    }
    return response;
  },
};

export const fetchClient = createFetchClient<paths>({
  baseUrl: typeof window === "undefined" ? "" : window.location.origin,
  credentials: "same-origin",
  // looked up per request, not captured once (tests replace fetch after this module loads)
  fetch: (request) => globalThis.fetch(request),
});
fetchClient.use(securityMiddleware);

/** TanStack Query hooks over the typed client: $api.useQuery("get", "/api/mappings", ...). */
export const $api = createQueryClient(fetchClient);
