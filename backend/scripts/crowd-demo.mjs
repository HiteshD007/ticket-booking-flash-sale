// A crowd buys seats for the same match, first without and then with a waiting room. Then a bot floods checkout.
//   node scripts/crowd-demo.mjs [people=200] [places=20]
//   SERVER = http://localhost:8090 (Compose, default; its login limits are relaxed for this)
// It switches the match's waiting room on and off as the seeded admin, and releases every seat it books.
const SERVER = process.env.SERVER ?? "http://localhost:8090";
const PEOPLE = Number(process.argv[2] ?? 200), PLACES = Number(process.argv[3] ?? 20);
const MATCH = "00000000-0000-0000-0000-00000000b001", ROOM = `/admin/matches/${MATCH}/waiting-room`;
const HOT_SEATS = 300;   // everybody wants the same good seats
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function call(method, path, token, body, headers) {
  const r = await fetch(`${SERVER}/api/v1${path}`, { method, body: body && JSON.stringify(body),
    headers: { "Content-Type": "application/json", ...(token && { Authorization: `Bearer ${token}` }), ...headers } });
  const text = await r.text();
  return { status: r.status, body: text.startsWith("{") ? JSON.parse(text) : null };
}
async function login(phone = `+9198${String(Math.floor(Math.random() * 1e8)).padStart(8, "0")}`) {
  await call("POST", "/auth/otp", null, { phone });
  const r = await call("POST", "/auth/login", null, { phone, code: "000000" });
  if (r.status !== 200) throw new Error(`login failed: ${r.status} ${JSON.stringify(r.body)}`);
  return r.body.accessToken;
}
async function users(n) {
  const all = [];
  while (all.length < n) all.push(...await Promise.all(Array.from({ length: Math.min(20, n - all.length) }, () => login())));
  return all;
}
const checkout = (token, seat) => call("POST", "/bookings", token, { matchId: MATCH, seatIndexes: [seat] }, { "Idempotency-Key": crypto.randomUUID() });
async function freeHotSeats() {
  const buf = new Uint8Array(await (await fetch(`${SERVER}/api/v1/matches/${MATCH}/seat-status`)).arrayBuffer());
  return Array.from({ length: HOT_SEATS }, (_, i) => i).filter((i) => ((buf[i >> 2] >> ((i & 3) * 2)) & 3) === 0);
}

async function crowd(tokens, withRoom) {
  let shopping = 0, most = 0, taken = 0, other = 0;
  const times = [], bookings = [], start = Date.now();
  await Promise.all(tokens.map(async (token) => {
    if (withRoom) {
      let p = (await call("POST", `/waiting-rooms/${MATCH}/join`, token)).body;
      while (p?.state !== "ADMITTED") {
        await sleep(p?.pollAfterMs ?? 2000);
        p = (await call("GET", `/waiting-rooms/${MATCH}`, token)).body;
      }
    }
    most = Math.max(most, ++shopping);
    for (let i = 0; i < 6; i++) {
      const free = await freeHotSeats();
      if (free.length === 0) break;
      await sleep(1000 + Math.random() * 1000);   // choosing
      const t = performance.now(), r = await checkout(token, free[Math.floor(Math.random() * free.length)]);
      times.push(performance.now() - t);
      if (r.status === 201) { bookings.push([token, r.body.id]); break; }
      if (r.body?.code === "SEATS_UNAVAILABLE") taken++; else other++;
    }
    shopping--;
  }));
  const seconds = (Date.now() - start) / 1000;
  await Promise.all(bookings.map(([token, id]) => call("POST", `/bookings/${id}/release`, token)));
  times.sort((a, b) => a - b);
  return { "shopping at once": most, "got seats": bookings.length, "\"just taken\"": taken, "other errors": other,
    "checkout p95 ms": Math.round(times[Math.floor(times.length * 0.95)] ?? 0), "seconds in all": Math.round(seconds) };
}

const admin = await login("+919000000001");
let failed = false;
try {
  await call("DELETE", ROOM, admin);
  console.log(`Logging in ${PEOPLE} people …`);
  const tokens = await users(PEOPLE);
  console.log("Without a waiting room …");
  const without = await crowd(tokens, false);
  await sleep(2500);
  const on = await call("PUT", ROOM, admin, { opensAt: new Date(Date.now() - 1000).toISOString(), maxActive: PLACES });
  if (on.status !== 200) throw new Error(`couldn't switch the waiting room on: ${on.status}`);
  await sleep(2500);   // every instance caches "no room" for 2 s
  console.log(`With a waiting room, ${PLACES} places …`);
  const withRoom = await crowd(tokens, true);
  console.table({ without, "with room": withRoom });
  if (withRoom["shopping at once"] > PLACES) { failed = true; console.log("✘ more people inside than places"); }

  const [cutter] = await users(1);
  const cut = await checkout(cutter, 5);
  console.log(`${cut.body?.code === "NOT_ADMITTED" ? "✔" : (failed = true, "✘")} checkout without waiting: ${cut.status} ${cut.body?.code}`);
  await call("DELETE", ROOM, admin);
  await sleep(2500);

  const [bot, human] = await users(2);
  const flood = Promise.all(Array.from({ length: 100 }, () => checkout(bot, 999_999)));   // a seat that doesn't exist
  const honest = await checkout(human, (await freeHotSeats())[0]);
  const counts = {};
  for (const r of await flood) counts[r.status] = (counts[r.status] ?? 0) + 1;
  console.log(`${counts[429] >= 80 ? "✔" : (failed = true, "✘")} a bot sends 100 checkouts at once: ${Object.entries(counts).map(([s, n]) => `${n} × ${s}`).join(", ")}`);
  console.log(`${honest.status === 201 ? "✔" : (failed = true, "✘")} someone else at the same moment: ${honest.status}`);
  if (honest.status === 201) await call("POST", `/bookings/${honest.body.id}/release`, human);
} finally {
  await call("DELETE", ROOM, admin);
}
process.exit(failed ? 1 : 0);
