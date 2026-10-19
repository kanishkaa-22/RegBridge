import "@testing-library/jest-dom/vitest";
import { cleanup } from "@testing-library/react";
import { afterAll, afterEach, beforeAll, beforeEach } from "vitest";
import { GUIDE_IDS } from "../help/pageGuides";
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

beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
// the "How to read this page" cards start closed in tests (guides.test.tsx tests them open), so their text doesn't
// mix with what other tests look for
beforeEach(() => {
  window.localStorage.clear();
  GUIDE_IDS.forEach((id) => window.localStorage.setItem(`regbridge.guide.${id}`, "closed"));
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
