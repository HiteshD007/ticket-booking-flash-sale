import { type APIRequestContext, type Page, expect, request, test } from "@playwright/test";

const MATCH = "00000000-0000-0000-0000-00000000b001";

/** A new user each time, so the 6-seat limit never gets in the way. Needs auth.otp.fixed-code=000000 (set in Compose). */
const newPhone = () => `+9198${String(Math.floor(Math.random() * 1e8)).padStart(8, "0")}`;
async function apiLogin(ctx: APIRequestContext): Promise<string> {
  const phone = newPhone();
  await ctx.post("/api/v1/auth/otp", { data: { phone } });
  const res = await ctx.post("/api/v1/auth/login", { data: { phone, code: "000000" } });
  expect(res.status()).toBe(200);
  return (await res.json()).accessToken;
}
/** page.request shares the browser's cookies, so this logs the page in. */
async function signIn(page: Page) {
  await apiLogin(page.request);
  await page.addInitScript(() => localStorage.setItem("signed-in", "1"));
}
async function someoneElse(baseURL: string | undefined) {
  const token = await apiLogin(await request.newContext({ baseURL }));
  return request.newContext({ baseURL, extraHTTPHeaders: { Authorization: `Bearer ${token}` } });
}

async function openBlock(page: Page, name: RegExp) {
  await page.goto("/matches"); // the home page shows only some of them
  await page.locator(`a[href="/match/${MATCH}"]`).click();
  await page.getByRole("button", { name }).first().click();
}
const seat = (page: Page, status = "available") => page.locator(`circle[data-status="${status}"]`);

test("browse, pick seats, log in at checkout, pay, log out", async ({ page }) => {
  await openBlock(page, /block .*seats available/);
  await seat(page).first().hover();
  await expect(page.getByRole("tooltip")).toContainText("₹");
  await seat(page).first().click();
  await seat(page).first().click(); // the first one is now "selected", so this is the next free seat
  await expect(page.getByText("Your seats (2/6)")).toBeVisible();

  await page.getByRole("button", { name: "Log in to check out" }).click();
  await page.getByLabel("Phone number").fill(newPhone().slice(3)); // without +91
  await page.getByRole("button", { name: "Send code" }).click();
  await page.getByLabel("Code").fill("111111");
  await page.getByRole("button", { name: "Log in", exact: true }).click();
  await expect(page.locator("#login-error")).toContainText("wrong or has expired");
  await page.getByLabel("Code").fill("000000");
  await page.getByRole("button", { name: "Log in", exact: true }).click();

  await expect(page.getByText("Your seats (2/6)")).toBeVisible(); // back on the match, nothing lost
  await page.getByRole("button", { name: "Checkout" }).click();
  await expect(page).toHaveURL(/\/booking\//);
  await expect(page.getByTestId("countdown")).toHaveText(/^(8:00|7:\d\d)$/);
  await page.getByRole("button", { name: /^Pay ₹/ }).click();
  await page.getByRole("button", { name: "Decline the card" }).click(); // now on the fake gateway's page
  await expect(page.getByText("The payment didn't go through")).toBeVisible();
  await page.getByRole("button", { name: /^Pay ₹/ }).click();
  await page.getByRole("button", { name: "Pay", exact: true }).click();
  await expect(page.getByText("Confirmed", { exact: true })).toBeVisible();

  await page.getByRole("link", { name: "My bookings" }).first().click();
  await expect(page.getByText("2 seats").first()).toBeVisible();

  await page.reload(); // the access token was only in memory; the cookie brings the session back
  await expect(page.getByText("2 seats").first()).toBeVisible();
  await page.getByRole("button", { name: "Log out" }).click();
  await expect(page.getByText("Log in to see your bookings.")).toBeVisible();
  await expect(page.getByText("2 seats")).toHaveCount(0);
  await page.reload();
  await expect(page.getByText("Log in to see your bookings.")).toBeVisible();
});

test("paying after giving up the seats: the money comes back", async ({ page }) => {
  const token = await apiLogin(page.request);
  await page.addInitScript(() => localStorage.setItem("signed-in", "1"));
  const headers = { Authorization: `Bearer ${token}` };
  const seatIndexes = [1000 + Math.floor(Math.random() * 900)];
  const res = await page.request.post("/api/v1/bookings", { headers: { ...headers, "Idempotency-Key": crypto.randomUUID() }, data: { matchId: MATCH, seatIndexes } });
  expect(res.status()).toBe(201);
  const { id } = await res.json();

  await page.goto(`/booking/${id}`);
  await page.getByRole("button", { name: /^Pay ₹/ }).click();
  await expect(page.getByRole("heading", { name: "Test payment gateway" })).toBeVisible();
  await page.request.post(`/api/v1/bookings/${id}/release`, { headers }); // e.g. in another tab
  await page.getByRole("button", { name: "Pay", exact: true }).click();
  await expect(page.getByText("Payment refunded")).toBeVisible({ timeout: 15_000 });
  await expect(page.getByText("Expired", { exact: true })).toBeVisible();
});

test("a seat taken by someone else leaves the selection; releasing frees the seats", async ({ page, baseURL }) => {
  await openBlock(page, /block .*seats available/);
  const target = seat(page).nth(5);
  const index = Number(await target.getAttribute("data-seat"));
  await target.click();
  await expect(page.getByText("Your seats (1/6)")).toBeVisible();

  // "Someone else": the same seat, booked straight through the API.
  const other = await someoneElse(baseURL);
  const res = await other.post("/api/v1/bookings", { headers: { "Idempotency-Key": crypto.randomUUID() }, data: { matchId: MATCH, seatIndexes: [index] } });
  expect(res.status()).toBe(201);
  await expect(page.getByText("Your seats (0/6)")).toBeVisible();
  await expect(page.locator(`circle[data-seat="${index}"]`)).toHaveAttribute("data-status", "held by someone");

  await other.post(`/api/v1/bookings/${(await res.json()).id}/release`);
  await expect(page.locator(`circle[data-seat="${index}"]`)).toHaveAttribute("data-status", "available");
});

test("two browsers: a hold shows up in the other one at once, without polling", async ({ page, browser, baseURL }) => {
  await signIn(page);
  await openBlock(page, /block .*seats available/);
  const other = await (await browser.newContext({ baseURL })).newPage();
  await openBlock(other, /block .*seats available/);
  await expect(other.locator('[data-live="true"]')).toBeVisible({ timeout: 10_000 });
  await other.waitForTimeout(500); // the reload that comes with going live

  let polls = 0;
  other.on("request", (r) => { if (r.url().endsWith("/seat-status")) polls++; });
  const target = seat(page).nth(8);
  const index = await target.getAttribute("data-seat");
  await target.click();
  await page.getByRole("button", { name: "Checkout" }).click();
  await expect(page).toHaveURL(/\/booking\//);
  const there = other.locator(`circle[data-seat="${index}"]`);
  await expect(there).toHaveAttribute("data-status", "held by someone", { timeout: 1_000 });

  await page.getByRole("button", { name: "Release seats" }).click();
  await expect(there).toHaveAttribute("data-status", "available", { timeout: 1_500 });
  expect(polls).toBe(0);
});

test("no WebSocket: the page falls back to polling", async ({ page, baseURL }) => {
  await page.routeWebSocket(/seat-updates/, (ws) => ws.close());
  await openBlock(page, /block .*seats available/);
  const index = Number(await seat(page).nth(9).getAttribute("data-seat"));
  const other = await someoneElse(baseURL);
  const res = await other.post("/api/v1/bookings", { headers: { "Idempotency-Key": crypto.randomUUID() }, data: { matchId: MATCH, seatIndexes: [index] } });
  expect(res.status()).toBe(201);
  await expect(page.locator(`circle[data-seat="${index}"]`)).toHaveAttribute("data-status", "held by someone", { timeout: 7_000 });
  await other.post(`/api/v1/bookings/${(await res.json()).id}/release`);
});
