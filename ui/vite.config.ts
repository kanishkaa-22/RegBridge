/// <reference types="vitest/config" />
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// The backend (Spring Boot) runs on 8080. In development the browser talks only to Vite (5173), which forwards the
// API, the API docs and Swagger UI there: one origin, so the session cookie, CSRF and SameSite work as in the built
// UI that Spring Boot serves itself.
const backend = "http://localhost:8080";

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    strictPort: true,
    // the AI learning evidence page imports the committed simulation report from ai-service/ (and only that folder)
    fs: { allow: [".", "../ai-service/simulation-output"] },
    proxy: {
      "/api": backend,
      "/v3": backend,
      "/swagger-ui": backend,
      "/swagger-ui.html": backend,
    },
  },
  build: {
    outDir: "dist",
    emptyOutDir: true,
    // everything except index.html lands in /assets/ with a content hash (the backend caches it for a year)
    assetsDir: "assets",
  },
  test: {
    environment: "jsdom",
    globals: true,
    setupFiles: ["src/test/setup.ts"],
    css: false,
    restoreMocks: true,
    // 20 s per test (default 5 s): the slowest tests type whole forms, and a fresh clone's first run (nothing cached
    // yet) or a busy machine pushed them past 5 s (found by following the README in a fresh clone)
    testTimeout: 20_000,
  },
});
