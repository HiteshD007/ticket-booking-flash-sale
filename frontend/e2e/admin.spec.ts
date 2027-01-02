import { type APIRequestContext, type Page, expect, request, test } from "@playwright/test";

const ADMIN = "+919000000001"; // seeded
const newPhone = () => `+9198${String(Math.floor(Math.random() * 1e8)).padStart(8, "0")}`;
const run = Date.now().toString(36).slice(-5); // names of this run, so it can be repeated
// A free day far ahead: a stadium takes one match per 4 hours.
const day = `2029-${String(1 + Math.floor(Math.random() * 12)).padStart(2, "0")}-${String(1 + Math.floor(Math.random() * 28)).padStart(2, "0")}`;

async function login(ctx: APIRequestContext, phone = newPhone()) {
  await ctx.post("/api/v1/auth/otp", { data: { phone } });
  const res = await ctx.post("/api/v1/auth/login", { data: { phone, code: "000000" } });
  expect(res.status()).toBe(200);
  return { Authorization: `Bearer ${(await res.json()).accessToken}` };
}
async function signIn(page: Page, phone?: string) {
  const headers = await login(page.request, phone);
  await page.addInitScript(() => localStorage.setItem("signed-in", "1"));
  return headers;
}

async function createStadium(page: Page, name: string) {
  await page.goto("/admin/stadiums/new");
  await page.getByLabel("Stadium name").fill(name);
  for (const [label, n] of [["Stands", "2"], ["Blocks per stand", "2"], ["Rows per block", "2"], ["Seats per row", "5"]] as const) await page.getByLabel(label, { exact: true }).fill(n);
  await page.getByRole("button", { name: "Build layout" }).click();
  await expect(page.getByRole("heading", { name: "40 seats" })).toBeVisible();
  await page.getByRole("button", { name: "Save stadium" }).click();
  await expect(page.getByRole("link", { name: new RegExp(`${name}.*40 seats`) })).toBeVisible();
}
/** Returns the match's id. */
async function createMatch(page: Page, home: string, away: string, stadium: string) {
  await page.goto("/admin/matches/new");
  await page.getByLabel("Home team").fill(home);
  await page.getByLabel("Away team").fill(away);
  await page.getByLabel("Stadium").selectOption({ label: `${stadium} (40 seats)` });
  await page.getByLabel("Starts at (India time)").fill(`${day}T19:30`);
  await page.getByLabel("Lower price (₹)").fill("1000");
  await page.getByLabel("Upper price (₹)").fill("500");
  await page.getByRole("button", { name: "Create match" }).click();
  await expect(page).toHaveURL(/\/admin\/matches\/[0-9a-f-]{36}$/);
  return page.url().split("/").pop()!;
}
async function confirm(page: Page, open: string, yes: string) {
  await page.getByRole("button", { name: open, exact: true }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: yes }).click();
}

test("admin: stadium, two matches at once, a flash sale, then cancel one and delete the rest", async ({ page, baseURL }) => {
  test.setTimeout(90_000);
  await signIn(page, ADMIN);
  const [one, two] = [`Oval ${run}`, `Park ${run}`];
  await createStadium(page, one);
  await createStadium(page, two);
  const first = await createMatch(page, `Lions ${run}`, "Tigers", one);
  const second = await createMatch(page, `Bears ${run}`, "Wolves", two);

  // The same stadium at the same time is refused, and the form says why.
  await page.goto("/admin/matches/new");
  await page.getByLabel("Home team").fill("Late");
  await page.getByLabel("Away team").fill("Comers");
  await page.getByLabel("Stadium").selectOption({ label: `${one} (40 seats)` });
  await page.getByLabel("Starts at (India time)").fill(`${day}T20:30`);
  await page.getByLabel("Lower price (₹)").fill("1");
  await page.getByLabel("Upper price (₹)").fill("1");
  await page.getByRole("button", { name: "Create match" }).click();
  await expect(page.getByText("another match within 4 hours")).toBeVisible();

  // A sale on one stand, open at once. Customers see it in the seat map.
  await page.goto(`/admin/matches/${first}`);
  await page.getByRole("button", { name: "New flash sale" }).click();
  await page.getByLabel("Discount (%)").fill("25");
  await page.getByLabel("Chosen blocks").check();
  await page.getByLabel("North", { exact: true }).check();
  await page.getByRole("button", { name: "Start sale" }).click();
  await expect(page.getByText("Open now")).toBeVisible();
  await page.goto(`/match/${first}`);
  await expect(page.getByRole("button", { name: /^North, block NA: .*from ₹750/ })).toBeVisible({ timeout: 25_000 });
  await expect(page.getByRole("button", { name: /^East, block EA: .*from ₹1,000/ })).toBeVisible();

  await page.goto(`/admin/matches/${first}`);
  await page.getByRole("button", { name: "Edit Flash sale" }).click();
  await page.getByLabel("Discount (%)").fill("40");
  await page.getByRole("button", { name: "Save sale" }).click();
  await expect(page.getByText("40% off: Flash sale")).toBeVisible();
  await confirm(page, "End now", "End sale");
  await expect(page.getByText("No sales yet")).toBeVisible();

  // Somebody books the first match: now it can only be cancelled.
  const customer = await request.newContext({ baseURL });
  const headers = await login(customer);
  const booked = await customer.post("/api/v1/bookings", { headers: { ...headers, "Idempotency-Key": crypto.randomUUID() }, data: { matchId: first, seatIndexes: [0] } });
  expect(booked.status()).toBe(201);
  await page.reload();
  await expect(page.getByText("its teams and time are fixed")).toBeVisible();
  await expect(page.getByRole("button", { name: "Delete match" })).toHaveCount(0);
  await confirm(page, "Cancel match", "Cancel match and refund");
  await expect(page.getByText("This match is cancelled.")).toBeVisible();
  const { id } = await booked.json();
  await expect.poll(async () => (await (await customer.get(`/api/v1/bookings/${id}`, { headers })).json()).status, { timeout: 15_000 }).toBe("CANCELLED");

  // The other one was never booked.
  await page.goto(`/admin/matches/${second}`);
  await confirm(page, "Delete match", "Delete match");
  await expect(page).toHaveURL(/\/admin$/);
  await page.goto("/admin/stadiums");
  await page.getByRole("link", { name: new RegExp(two) }).click();
  await confirm(page, "Delete stadium", "Delete stadium");
  await expect(page.getByRole("link", { name: new RegExp(one) })).toBeVisible();
  await expect(page.getByRole("link", { name: new RegExp(two) })).toHaveCount(0);
});

test("a paid ticket for a cancelled match is refunded", async ({ page, baseURL }) => {
  test.setTimeout(90_000);
  const api = await request.newContext({ baseURL });
  const admin = await login(api, ADMIN);
  const send = async (method: "post" | "put", path: string, data: unknown) => (await api[method](`/api/v1/admin${path}`, { headers: admin, data })).json();
  const stadium = await send("post", "/stadiums", { name: `Refund ${run}`, country: "India" });
  await send("put", `/stadiums/${stadium.id}/layout`, { stands: [{ name: "North", blocks: [{ code: "NA", tier: "LOWER", covered: false, rows: [{ label: "A", seatCount: 5 }] }] }] });
  const block = (await (await api.get(`/api/v1/stadiums/${stadium.id}/layout`)).json()).stands[0].blocks[0].id;
  const match = await send("post", "/matches", { stadiumId: stadium.id, homeTeam: `Paid ${run}`, awayTeam: "Back", startsAt: `${day}T10:00:00Z`, prices: [{ blockId: block, price: 900 }] });

  const headers = await signIn(page);
  const booked = await page.request.post("/api/v1/bookings", { headers: { ...headers, "Idempotency-Key": crypto.randomUUID() }, data: { matchId: match.id, seatIndexes: [2] } });
  await page.goto(`/booking/${(await booked.json()).id}`);
  await page.getByRole("button", { name: /^Pay ₹/ }).click();
  await page.getByRole("button", { name: "Pay", exact: true }).click();
  await expect(page.getByText("Confirmed", { exact: true })).toBeVisible();

  await send("post", `/matches/${match.id}/cancel`, {});
  await expect(async () => {
    await page.reload();
    await expect(page.getByText("Payment refunded")).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 40_000 });
  await expect(page.getByText("This match was cancelled")).toBeVisible();
});

test("customers find matches by team and stadium; the admin area is closed to them", async ({ page }) => {
  await page.goto("/matches");
  const all = page.locator('a[href^="/match/"]');
  await expect(all.first()).toBeVisible();
  await page.getByRole("searchbox").fill("no such team");
  await expect(all).toHaveCount(0);
  await page.getByRole("button", { name: "Show all matches" }).click();
  await expect(all.first()).toBeVisible();

  await signIn(page);
  await page.goto("/admin");
  await expect(page.getByText("This area is for admins.")).toBeVisible();
  await expect(page.getByRole("link", { name: "Admin" })).toHaveCount(0);
});
