// What users feel while a dependency is slow or gone. Runs against Compose only (it pauses containers).
//   node scripts/resilience-demo.mjs
// Then the same without circuit breakers, to compare (PowerShell):
//   $env:BREAKERS="false"; docker compose --profile app up -d main-service payment-service; node scripts/resilience-demo.mjs
//   Remove-Item Env:BREAKERS; docker compose --profile app up -d main-service payment-service
import { execFileSync } from "node:child_process";

const API = "http://localhost:8090/api/v1", GATEWAY = "http://localhost:9100", REDIS = "ticketing-redis-1";
const MATCH = "00000000-0000-0000-0000-00000000b001";
const USERS = 60, SECONDS = 12;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function call(path, { token, body, ...init } = {}) {
  const start = performance.now();
  const r = await fetch(`${API}${path}`, { ...init, body: body && JSON.stringify(body),
    headers: { "Content-Type": "application/json", ...(token && { Authorization: `Bearer ${token}` }), ...init.headers } });
  const text = await r.text();
  return { status: r.status, ms: performance.now() - start, body: text.startsWith("{") ? JSON.parse(text) : null };
}

async function newUser() {
  const phone = `+9197${String(Math.floor(Math.random() * 1e8)).padStart(8, "0")}`;
  await call("/auth/otp", { method: "POST", body: { phone } });
  const { status, body } = await call("/auth/login", { method: "POST", body: { phone, code: "000000" } });
  if (status !== 200) throw new Error(`login: ${status}`);
  return { token: body.accessToken };
}

const book = (token, seat) => call("/bookings", { method: "POST", token, headers: { "Idempotency-Key": crypto.randomUUID() }, body: { matchId: MATCH, seatIndexes: [seat] } });
const randomSeat = () => Math.floor(Math.random() * 1900);
const gatewayMode = async (mode) => {
  const r = await fetch(`${GATEWAY}/mode/${mode}`, { method: "PUT", headers: { Authorization: "Bearer dev-api-key" } });
  if (!r.ok) throw new Error(`fake gateway: ${r.status}`);
};

function report(what, results) {
  const ms = results.map((r) => r.ms).sort((a, b) => a - b);
  const at = (p) => `${Math.round(ms[Math.min(ms.length - 1, Math.floor(ms.length * p))])} ms`.padStart(8);
  const statuses = Object.entries(Object.groupBy(results, (r) => r.status)).map(([s, l]) => `${l.length} × ${s}`).join(", ");
  console.log(`  ${what.padEnd(12)} half within ${at(0.5)}   95% within ${at(0.95)}   ${statuses}`);
}

/** Every user acts every 2 s (the rate limit for checkout) and reads their bookings, which nginx never caches. */
async function underLoad(what, action) {
  const actions = [], reads = [], end = Date.now() + SECONDS * 1000;
  await Promise.all(users.map(async (u, i) => {
    await sleep((i / USERS) * 2000);
    while (Date.now() < end) {
      const next = sleep(2200);
      const [a, r] = await Promise.all([action(u), call("/me/bookings", { token: u.token })]);
      actions.push(a);
      reads.push(r);
      await next;
    }
  }));
  report(what, actions);
  report("My bookings", reads);
}

async function recovers(check) {
  const start = Date.now();
  while (Date.now() - start < 30_000) {
    if (await check()) return console.log(`  works again after ${((Date.now() - start) / 1000).toFixed(1)} s`);
    await sleep(250);
  }
  throw new Error("didn't recover within 30 s");
}

const users = [];
for (let i = 0; i < USERS; i += 20) users.push(...await Promise.all(Array.from({ length: 20 }, newUser)));
await Promise.all(users.map(async (u) => {
  let r;
  for (let i = 0; i < 4 && !u.booking; i++) {
    r = await book(u.token, randomSeat());
    if (r.status === 201) u.booking = r.body.id;
  }
  if (!u.booking) throw new Error(`no booking: ${r.status} ${JSON.stringify(r.body)}`);
}));

try {
  await sleep(6000);   // lets the rate limit recover
  const pay = (u) => call(`/bookings/${u.booking}/payments`, { method: "POST", token: u.token });
  for (const mode of ["slow", "failing"]) {
    console.log(`\nThe payment company is ${mode}`);
    await gatewayMode(mode);
    await underLoad("Pay", pay);
    await gatewayMode("normal");
    const u = users[mode === "slow" ? 0 : 1];
    await recovers(async () => (await pay(u)).status === 200);
    await sleep(6000);
  }

  console.log("\nRedis hangs (docker pause)");
  execFileSync("docker", ["pause", REDIS]);
  try {
    await underLoad("Checkout", (u) => book(u.token, randomSeat()));
  } finally {
    execFileSync("docker", ["unpause", REDIS]);
  }
  let next = 0;   // another user each time, or the rate limit gets in the way. 409 = seat taken, so holds work again
  await recovers(async () => [201, 409].includes((await book(users[next++ % USERS].token, randomSeat())).status));
} finally {
  await gatewayMode("normal");
  await sleep(5000);   // every instance has its own breaker: until all are closed, a release can't reach Redis
  await Promise.all(users.map((u) => u.booking && call(`/bookings/${u.booking}/release`, { method: "POST", token: u.token })));
}
