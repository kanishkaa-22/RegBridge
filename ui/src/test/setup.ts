import "@testing-library/jest-dom/vitest";
import { cleanup, configure } from "@testing-library/react";
import { afterAll, afterEach, beforeAll, beforeEach } from "vitest";
import { HINT_KEY } from "../help/PageGuide";
import { server } from "./server";

// jsdom lacks these browser APIs that Mantine uses
Object.defineProperty(window, "matchMedia", {
  writable: true,
  value: (query: string) => ({
    matches: false,
    media: query,
    onchange: null,
    addListener: () => {},
    removeListener: () => {},
    addEventListener: () => {},
    removeEventListener: () => {},
    dispatchEvent: () => false,
  }),
});
class NoResizeObserver {
  observe() {}
  unobserve() {}
  disconnect() {}
}
window.ResizeObserver = NoResizeObserver as unknown as typeof ResizeObserver;
window.HTMLElement.prototype.scrollIntoView = () => {};
// Mantine's autosizing textarea listens for web fonts loading
Object.defineProperty(document, "fonts", {
  configurable: true,
  value: { addEventListener: () => {}, removeEventListener: () => {}, ready: Promise.resolve() },
});

// findBy... waits up to 10 s (default 1 s): on a busy machine a correct page can take several seconds to render
// (3 s still failed once while the backend tests ran alongside); a passing test is not slowed by it
configure({ asyncUtilTimeout: 10_000 });

beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
// the first-visit hint starts dismissed in tests (guides.test.tsx tests it), so its line doesn't mix with what other
// tests look for
beforeEach(() => {
  window.localStorage.clear();
  window.localStorage.setItem(HINT_KEY, "1");
});
afterEach(() => {
  cleanup();
  server.resetHandlers();
  document.cookie.split(";").forEach((cookie) => {
    const name = cookie.split("=")[0]?.trim();
    if (name) {
      document.cookie = `${name}=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/`;
    }
  });
});
afterAll(() => server.close());
