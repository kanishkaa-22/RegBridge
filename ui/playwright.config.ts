import { defineConfig } from "@playwright/test";

/**
 * End-to-end smoke test (npm run e2e): the real backend with the built UI, on a throwaway PostgreSQL 18 container
 * with the seed (e2e/global-setup.ts starts both and removes them afterwards), driven through an installed Edge.
 * Never touches regbridge_dev. Needs Docker Desktop running and the UI built into the backend (npm run build:backend).
 */
export const E2E_PORT = Number(process.env.REGBRIDGE_E2E_PORT ?? "18080");

export default defineConfig({
  testDir: "e2e",
  testMatch: "*.e2e.ts",
  globalSetup: "./e2e/global-setup.ts",
  workers: 1,
  timeout: 90_000,
  reporter: [["list"]],
  outputDir: "test-results/e2e",
  use: {
    baseURL: `http://localhost:${E2E_PORT}`,
    channel: process.env.REGBRIDGE_CHECK_BROWSER ?? "msedge",
    screenshot: "only-on-failure",
    trace: "retain-on-failure",
  },
});
