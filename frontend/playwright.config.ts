import { defineConfig } from "@playwright/test";

/** Needs a running stack with the fake payment gateway; see CONTEXT.md. BASE_URL picks the target. */
export default defineConfig({
  testDir: "./e2e",
  workers: 1, // one seed user with a 6-seat limit, so tests can't run side by side
  reporter: "list",
  use: { baseURL: process.env.BASE_URL ?? "http://localhost:3000", screenshot: "only-on-failure" },
});
