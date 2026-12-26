// Books a seat and pays through the fake gateway, once per case. Shows how each one ends.
//   node scripts/pay-demo.mjs [case ...]        cases: pay twice decline release late lost   (default: all; `lost` takes over a minute)
//   SERVER = http://localhost:8090 (Compose, default) or http://localhost:8000 (IntelliJ, with auth.otp.fixed-code=000000)
const SERVER = process.env.SERVER ?? "http://localhost:8090", GATEWAY = "http://localhost:9100";
const MATCH = "00000000-0000-0000-0000-00000000b001";
const cases = process.argv.slice(2).length ? process.argv.slice(2) : ["pay", "twice", "decline", "release", "late", "lost"];
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function call(path, { token, body, ...init } = {}) {
  const r = await fetch(`${SERVER}/api/v1${path}`, { ...init, body: body && JSON.stringify(body),
    headers: { "Content-Type": "application/json", ...(token && { Authorization: `Bearer ${token}` }), ...init.headers } });
  const text = await r.text();
  if (!r.ok) throw new Error(`${path}: ${r.status} ${text}`);
  return text ? JSON.parse(text) : null;
}

/** A new user per case, so nobody runs into the 6-seat limit. */
async function newUser() {
  const phone = `+9198${String(Math.floor(Math.random() * 1e8)).padStart(8, "0")}`;
  await call("/auth/otp", { method: "POST", body: { phone } });
  return (await call("/auth/login", { method: "POST", body: { phone, code: "000000" } })).accessToken;
}

async function book(token) {
  for (let i = 0; i < 20; i++) {
    const seat = Math.floor(Math.random() * 1900);
    try {
      return await call("/bookings", { method: "POST", token, headers: { "Idempotency-Key": crypto.randomUUID() }, body: { matchId: MATCH, seatIndexes: [seat] } });
    } catch (e) { if (!e.message.includes("409")) throw e; }
  }
  throw new Error("no free seat found");
}

const startPayment = (token, id) => call(`/bookings/${id}/payments`, { method: "POST", token });
/** What the buttons on the pay page do. */
const press = (link, outcome) => fetch(link.checkoutUrl, { method: "POST", redirect: "manual", body: new URLSearchParams({ outcome }) });
const order = async (link) => (await fetch(`${GATEWAY}/orders/${link.checkoutUrl.split("/").pop()}`, { headers: { Authorization: "Bearer dev-api-key" } })).json();

async function until(what, check, seconds = 120) {
  const start = Date.now();
  while (Date.now() - start < seconds * 1000) {
    if (await check()) return `${what} after ${((Date.now() - start) / 1000).toFixed(1)} s`;
    await sleep(200);
  }
  throw new Error(`not ${what} within ${seconds} s`);
}

let failed = false;
await Promise.all(cases.map(async (name) => {
  try {
    const token = await newUser(), booking = await book(token), link = await startPayment(token, booking.id);
    const is = (status) => async () => (await call(`/bookings/${booking.id}`, { token })).status === status;
    let result;
    if (name === "decline") {
      await press(link, "decline");
      let retry;
      await until("retry possible", async () => (retry = await startPayment(token, booking.id)).paymentId !== link.paymentId, 10);
      await press(retry, "pay");
      result = `declined, second try ${await until("CONFIRMED", is("CONFIRMED"))}`;
    } else if (name === "release") {
      await call(`/bookings/${booking.id}/release`, { method: "POST", token });
      await press(link, "pay");
      result = `seats given up, then paid: ${await until("refunded", async () => (await order(link)).refunded)}`;
    } else {
      await press(link, name);
      result = await until("CONFIRMED", is("CONFIRMED"));
      await sleep(3000);
      if ((await order(link)).refunded) throw new Error("confirmed AND refunded");
    }
    console.log(`✔ ${name.padEnd(8)} ${result}`);
  } catch (e) {
    failed = true;
    console.log(`✘ ${name.padEnd(8)} ${e.message}`);
  }
}));
process.exit(failed ? 1 : 0);
