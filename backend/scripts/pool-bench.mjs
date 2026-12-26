// How many DB connections should main-service have? One instance, the same load, different pool sizes.
//   node scripts/pool-bench.mjs [sizes, default 2 5 10 20 50]       Compose only; about 2 minutes per size
// The load runs in a container on the private network, straight at main-service: the API gateway would limit it.
import { execFileSync } from "node:child_process";

const USERS = 200, WARM_UP = 60_000, MEASURE = 20_000;   // a fresh JVM is ~3× slower until its hot code is compiled
const MATCH = "00000000-0000-0000-0000-00000000b001";
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

if (process.argv[2] === "load") await load(); else await compare();

async function compare() {
  const sizes = process.argv.slice(2).length ? process.argv.slice(2) : ["2", "5", "10", "20", "50"];
  try {
    console.log(`${USERS} users: checkout, read the booking, release, without pauses`);
    for (const size of sizes) {
      start(size, 1);
      const result = execFileSync("docker", ["run", "--rm", "--network", "ticketing_backend", "-v", `${import.meta.dirname}:/scripts:ro`,
        "node:24-alpine", "node", "/scripts/pool-bench.mjs", "load"], { encoding: "utf8" });
      console.log(`pool ${size.padStart(3)}   ${result.trim()}`);
    }
  } finally {
    execFileSync("docker", ["exec", "ticketing-postgres-1", "psql", "-U", "ticketing", "-d", "ticketing", "-c",
      "DELETE FROM bookings WHERE idempotency_key LIKE 'bench-%' AND status = 'EXPIRED'"], { stdio: "pipe" });
    start("20", 2);
  }
}

function start(size, instances) {
  execFileSync("docker", ["compose", "--profile", "app", "up", "-d", "--no-deps", "--wait", "--scale", `main-service=${instances}`, "main-service"],
    { env: { ...process.env, DB_POOL_SIZE: size }, stdio: "pipe", cwd: `${import.meta.dirname}/..` });
}

async function load() {
  const post = (url, body, headers) => fetch(url, { method: "POST", headers: { "Content-Type": "application/json", ...headers }, body: JSON.stringify(body) });
  const tokens = await Promise.all(Array.from({ length: USERS }, async (_, i) => {
    await sleep(i * 10);
    const phone = `+9196${String(Math.floor(Math.random() * 1e8)).padStart(8, "0")}`;
    await post("http://auth-service:8081/api/v1/auth/otp", { phone });
    const r = await post("http://auth-service:8081/api/v1/auth/login", { phone, code: "000000" });
    if (!r.ok) throw new Error(`login: ${r.status}`);
    return (await r.json()).accessToken;
  }));

  const API = "http://main-service:8080/api/v1", begin = Date.now(), end = begin + WARM_UP + MEASURE;
  const times = [], statuses = {};
  const timed = async (request) => {
    const start = performance.now(), r = await request(), body = await r.text();
    if (Date.now() > begin + WARM_UP && Date.now() < end) {
      times.push(performance.now() - start);
      statuses[r.status] = (statuses[r.status] ?? 0) + 1;
    }
    return r.status === 201 ? JSON.parse(body).id : null;
  };
  await Promise.all(tokens.map(async (token) => {
    const auth = { Authorization: `Bearer ${token}` };
    while (Date.now() < end) {
      const seat = Math.floor(Math.random() * 1900);
      const id = await timed(() => post(`${API}/bookings`, { matchId: MATCH, seatIndexes: [seat] }, { ...auth, "Idempotency-Key": `bench-${crypto.randomUUID()}` }));
      if (!id) continue;
      await timed(() => fetch(`${API}/bookings/${id}`, { headers: auth }));
      for (let i = 0; i < 5 && (await timedRelease(id, auth)) !== 204; i++) await sleep(100);
    }
  }));
  async function timedRelease(id, auth) {
    let status;
    await timed(async () => { const r = await post(`${API}/bookings/${id}/release`, {}, auth); status = r.status; return r; });
    return status;
  }
  times.sort((a, b) => a - b);
  const at = (p) => `${Math.round(times[Math.floor(times.length * p)])} ms`.padStart(8);
  console.log(`${String(Math.round(times.length / (MEASURE / 1000))).padStart(5)} requests/s   half within ${at(0.5)}   99% within ${at(0.99)}   `
    + Object.entries(statuses).map(([s, n]) => `${n} × ${s}`).join(", "));
}
