// Many viewers of one match, spread over the given servers; then one hold. How fast does everyone see it?
//   node ws-demo.mjs [connections] [server ...]      default: 1500 http://localhost:8090
// From Windows, Docker Desktop's port forwarding stops at ~2000 connections. For more, run it in a container on the
// Compose network, against http://cdn:80.
// AUTH = where to log in, if not the first server (needs auth.otp.fixed-code=000000, set in Compose).
// The hold goes to the FIRST server only, so with two instances listed this also proves the Redis fan-out.
const [count = "1500", ...rest] = process.argv.slice(2);
const servers = rest.length ? rest : ["http://localhost:8090"];
const N = Number(count), ROUNDS = 10;
const MATCH = "00000000-0000-0000-0000-00000000b001";
const phone = "+919000000002", auth = `${process.env.AUTH ?? servers[0]}/api/v1/auth`;
const post = (url, body) => fetch(url, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
await post(`${auth}/otp`, { phone });
const login = await post(`${auth}/login`, { phone, code: "000000" });
if (!login.ok) throw new Error(`login: ${login.status} ${await login.text()}`);
const headers = { Authorization: `Bearer ${(await login.json()).accessToken}`, "Content-Type": "application/json" };

let seat, sentAt, latencies = [], closed = 0;
const open = (i) => new Promise((resolve, reject) => {
  const ws = new WebSocket(`${servers[i % servers.length].replace(/^http/, "ws")}/api/v1/matches/${MATCH}/seat-updates`);
  ws.onopen = () => resolve(ws);
  ws.onerror = () => reject(new Error(`connection ${i} failed`));
  ws.onclose = () => closed++;
  ws.onmessage = (e) => { if (JSON.parse(e.data).seats.HELD?.includes(seat)) latencies.push(performance.now() - sentAt); };
});
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const t0 = performance.now(), sockets = [];
for (let i = 0; i < N; i += 100) sockets.push(...await Promise.all(Array.from({ length: Math.min(100, N - i) }, (_, k) => open(i + k))));
console.log(`${N} connected over ${servers.length} server(s) in ${Math.round(performance.now() - t0)} ms`);

const all = [];
let missed = 0;
for (let r = 0; r < ROUNDS; r++) {
  seat = 1500 + r; latencies = []; sentAt = performance.now();
  const res = await fetch(`${servers[0]}/api/v1/bookings`, { method: "POST", headers: { ...headers, "Idempotency-Key": crypto.randomUUID() }, body: JSON.stringify({ matchId: MATCH, seatIndexes: [seat] }) });
  if (res.status !== 201) throw new Error(`checkout: ${res.status} ${await res.text()}`);
  const { id } = await res.json();
  await sleep(1500);
  missed += N - latencies.length;
  all.push(...latencies);
  await fetch(`${servers[0]}/api/v1/bookings/${id}/release`, { method: "POST", headers });
  await sleep(300);
}
all.sort((a, b) => a - b);
const pct = (p) => Math.round(all[Math.min(all.length - 1, Math.floor(all.length * p))]);
console.log(`checkout click → seen by a viewer: p50 ${pct(0.5)} ms, p99 ${pct(0.99)} ms, max ${pct(1)} ms; missed ${missed} of ${N * ROUNDS}; dropped connections ${closed}`);
process.exit(0);
