import { type APIRequestContext, expect, request, test } from "@playwright/test";

const MATCH = "00000000-0000-0000-0000-00000000b001";
const ADMIN = "+919000000001"; // seeded
const newPhone = () => `+9198${String(Math.floor(Math.random() * 1e8)).padStart(8, "0")}`;

async function login(ctx: APIRequestContext, phone = newPhone()) {
  await ctx.post("/api/v1/auth/otp", { data: { phone } });
  const res = await ctx.post("/api/v1/auth/login", { data: { phone, code: "000000" } });
  expect(res.status()).toBe(200);
  return { Authorization: `Bearer ${(await res.json()).accessToken}` };
}

let api: APIRequestContext, admin: { Authorization: string };
const room = `/api/v1/admin/matches/${MATCH}/waiting-room`;
/** "No waiting room" may be cached for 2 s by each instance plus 2 s by nginx, and an earlier test may have asked for it. */
async function openRoom(opensInMs: number) {
  const res = await api.put(room, { headers: admin, data: { opensAt: new Date(Date.now() + opensInMs).toISOString(), maxActive: 1 } });
  expect(res.status()).toBe(200);
  await new Promise((r) => setTimeout(r, 4_500));
}
test.beforeAll(async ({ baseURL }) => {
  api = await request.newContext({ baseURL });
  admin = await login(api, ADMIN);
});
test.afterEach(async () => { await api.delete(room, { headers: admin }); });

test("wait in line, get in when someone finishes, check out", async ({ page }) => {
  // One place, and somebody has it.
  const first = await login(api);
  await openRoom(-1000);
  await expect(async () => {
    expect((await (await api.post(`/api/v1/waiting-rooms/${MATCH}/join`, { headers: first })).json()).state).toBe("ADMITTED");
  }).toPass();

  const mine = await login(page.request);
  await page.addInitScript(() => localStorage.setItem("signed-in", "1"));
  await page.goto(`/match/${MATCH}`);
  await page.getByRole("button", { name: "Join the queue" }).click();
  await expect(page.getByTestId("people-ahead")).toHaveText("0");
  await expect(page.getByText("Choose a block")).toHaveCount(0);
  await page.reload();
  await expect(page.getByTestId("people-ahead")).toHaveText("0");

  // Skipping the page doesn't help.
  const book = (headers: { Authorization: string }, seat: number) => api.post("/api/v1/bookings", {
    headers: { ...headers, "Idempotency-Key": crypto.randomUUID() }, data: { matchId: MATCH, seatIndexes: [seat] } });
  const refused = await book(mine, 1500);
  expect(refused.status()).toBe(409);
  expect((await refused.json()).code).toBe("NOT_ADMITTED");

  // The first person checks out, so the place is free.
  let id = "";
  await expect(async () => {
    const res = await book(first, 1000 + Math.floor(Math.random() * 900));
    expect(res.status()).toBe(201);
    id = (await res.json()).id;
  }).toPass({ intervals: [2_500] });
  await expect(page.getByTestId("shopping-time")).toBeVisible({ timeout: 10_000 });
  await expect(page).toHaveTitle("It's your turn!");

  await page.getByRole("button", { name: /block .*seats available/ }).first().click();
  await page.locator('circle[data-status="available"]').nth(3).click();
  await page.getByRole("button", { name: "Checkout" }).click();
  await expect(page).toHaveURL(/\/booking\//);
  await page.getByRole("button", { name: "Release seats" }).click();
  await api.post(`/api/v1/bookings/${id}/release`, { headers: first });
});

test("before it opens: a countdown and no position", async ({ page }) => {
  await openRoom(600_000);
  await login(page.request);
  await page.addInitScript(() => localStorage.setItem("signed-in", "1"));
  await page.goto(`/match/${MATCH}`);
  await page.getByRole("button", { name: "Join the queue" }).click();
  await expect(page.getByText("You're in", { exact: true })).toBeVisible();
  await expect(page.getByText(/Opens in 9:\d\d/)).toBeVisible();
  await expect(page.getByTestId("people-ahead")).toHaveCount(0);
});
