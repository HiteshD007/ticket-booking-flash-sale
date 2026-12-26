// Deploys under load: a good version, then two broken ones. Needs a deployed stack (node scripts/deploy.mjs <commit id>).
//   node scripts/deploy-demo.mjs          node scripts/deploy-demo.mjs good 3   only the good one, 3 times (rare failures)
// The "versions" are the running images with a small change, made on this machine. The original one is put back at the end.
import { execFileSync, spawn } from "node:child_process";
import { readFileSync } from "node:fs";

const API = "http://localhost:8090/api/v1", MATCH = "00000000-0000-0000-0000-00000000b001", USERS = 12;
const REGISTRY = process.env.REGISTRY ?? "ghcr.io/hiteshd007/ticket-booking-flash-sale";
const SERVICES = ["main-service", "payment-service", "notification-service", "auth-service", "api-gateway", "frontend"];
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const docker = (args, input) => execFileSync("docker", args, { encoding: "utf8", input, stdio: "pipe" });
const auth = docker(["ps", "-q", "--filter", "label=com.docker.compose.project=ticketing-prod", "--filter", "label=com.docker.compose.service=auth-service"]).trim();
const original = JSON.parse(readFileSync(`${import.meta.dirname}/../.deployed.json`, "utf8")).at(-1).tag;

async function call(path, { token, body, ...init } = {}) {
  const r = await fetch(`${API}${path}`, { ...init, body: body && JSON.stringify(body), signal: AbortSignal.timeout(15_000),
    headers: { "Content-Type": "application/json", ...(token && { Authorization: `Bearer ${token}` }), ...init.headers } });
  const text = await r.text();
  return { status: r.status, body: text.startsWith("{") ? JSON.parse(text) : null };
}

/** No fixed code here, so read it where it's "sent": auth-service's log (D-031). */
async function newUser() {
  const phone = `+9195${String(Math.floor(Math.random() * 1e8)).padStart(8, "0")}`;
  await call("/auth/otp", { method: "POST", body: { phone } });
  let code;
  for (let i = 0; i < 20 && !code; i++, await sleep(100)) {
    code = docker(["logs", "--since", "30s", auth]).match(new RegExp(`OTP for \\${phone}: (\\d+)`))?.[1];
  }
  const { status, body } = await call("/auth/login", { method: "POST", body: { phone, code } });
  if (status !== 200) throw new Error(`login: ${status}`);
  return body.accessToken;
}

const results = {};
let stop = false;
async function count(what, request) {
  let outcome, answer;
  try {
    answer = await request();
    outcome = answer.status >= 500 ? `${answer.status}` : "ok";
  } catch (e) { outcome = e.cause?.code ?? e.name; }
  ((results[what] ??= {})[outcome] ??= 0);
  results[what][outcome]++;
  return answer;
}
async function user(token) {
  while (!stop) {
    await count("read", () => call(`/matches/${MATCH}?x=${Math.random()}`));   // past nginx's cache
    await count("read", () => call("/me/bookings", { token }));
    const booked = await count("checkout", () => call("/bookings", { method: "POST", token, headers: { "Idempotency-Key": crypto.randomUUID() },
      body: { matchId: MATCH, seatIndexes: [Math.floor(Math.random() * 1900)] } }));
    if (booked?.status === 201) await count("release", () => call(`/bookings/${booked.body.id}/release`, { method: "POST", token }));
    await sleep(2200);   // the rate limit for checkout
  }
}

function build(tag, change, services) {
  for (const s of SERVICES) {
    if (services.includes(s)) docker(["build", "-q", "-t", `${REGISTRY}/${s}:${tag}`, "-"], `FROM ${REGISTRY}/${s}:${original}\n${change}\n`);
    else docker(["tag", `${REGISTRY}/${s}:${original}`, `${REGISTRY}/${s}:${tag}`]);
  }
}
const deploy = (tag) => new Promise((done) => spawn("node", [`${import.meta.dirname}/deploy.mjs`, tag], { stdio: "inherit" }).on("exit", done));
function report(title) {
  console.log(`   users during "${title}": ${Object.entries(results).map(([what, o]) => `${what} ${Object.entries(o).map(([k, n]) => `${n} ${k}`).join(", ")}`).join(" · ")}\n`);
  for (const k of Object.keys(results)) delete results[k];
}

const tokens = [];
for (let i = 0; i < USERS; i++) tokens.push(await newUser());
const load = tokens.map((t, i) => sleep(i * 180).then(() => user(t)));
await sleep(5000);
try {
  const versions = [
    ["a good version of every service", "demo-good", "LABEL version=good", SERVICES],
    ["a version that can't start", "demo-crash", `ENV SPRING_APPLICATION_JSON='{"booking.lock-strategy":"oops"}'`, ["main-service"]],
    ["a version that starts, but can't reach Redis", "demo-redis", `ENV SPRING_APPLICATION_JSON='{"spring.data.redis.host":"oops"}'`, ["main-service"]],
  ];
  const repeat = process.argv[2] === "good" && Array.from({ length: Number(process.argv[3] ?? 3) }, (_, i) => [`good version ${i + 1}`, `demo-good${i + 1}`, `LABEL version=good${i + 1}`, SERVICES]);
  for (const [title, tag, change, services] of repeat || versions) {
    console.log(`── Deploying ${title}`);
    build(tag, change, services);
    await deploy(tag);
    await sleep(6000);
    report(title);
  }
} finally {
  stop = true;
  await Promise.all(load);
  console.log("── Putting the original version back");
  await deploy(original);
}
