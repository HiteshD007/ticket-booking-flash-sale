// Deploys a version: the images CI published for a commit (D-056, D-057).
//   node scripts/deploy.mjs <commit id>     the full id; the same command with an older one rolls back
//   node scripts/deploy.mjs status
// Every service is replaced one instance at a time: start a new one, wait until it's healthy, then stop an old one (D-058).
// main-service comes first, and its first new instance is the canary: it gets a share of the real traffic and is checked
// before anything old is stopped.
// REGISTRY=… picks another registry.
import { execFileSync } from "node:child_process";
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { createSecrets } from "./secrets.mjs";

const REGISTRY = process.env.REGISTRY ?? "ghcr.io/hiteshd007/ticket-booking-flash-sale";
const PROJECT = "ticketing-prod", CANARY_SECONDS = 20, MAX_ERROR_SHARE = 0.02, SLOW_SECONDS = 3;
const SERVICES = { "main-service": 2, "payment-service": 1, "notification-service": 1, "auth-service": 1, "api-gateway": 1, frontend: 1 };   // instances
const BACKEND = `${import.meta.dirname}/..`, HISTORY = `${BACKEND}/.deployed.json`;

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const docker = (...args) => execFileSync("docker", args, { encoding: "utf8", stdio: "pipe", env: { ...process.env, REGISTRY, TAG: tag } }).trim();
const compose = (...args) => docker("compose", "--project-directory", BACKEND, "-f", `${BACKEND}/compose.yaml`, "-f", `${BACKEND}/compose.deploy.yaml`, "--profile", "app", ...args);
const log = (text) => console.log(`${new Date().toTimeString().slice(0, 8)}  ${text}`);
const history = () => (existsSync(HISTORY) ? JSON.parse(readFileSync(HISTORY, "utf8")) : []);
const image = (service) => `${REGISTRY}/${service}:${tag}`;

const tag = process.argv[2];
if (!tag) fail("which version? node scripts/deploy.mjs <commit id>");
if (tag === "status") {
  for (const { tag, at } of history().slice(-5)) console.log(`${at}  ${tag}`);
  process.exit();
}
if (!/^[\w.-]+$/.test(tag)) fail("that's not a version");

try {
  await deploy();
} catch (e) {
  fail(e.stderr || e.message);
}

async function deploy() {
  if (docker("ps", "-q", "--filter", "label=com.docker.compose.project=ticketing")) {
    fail("the development stack is running and uses the same ports. Stop it first: docker compose --profile app stop");
  }
  const created = createSecrets();
  if (created.length) log(`created ${created.length} secrets in backend/secrets`);
  for (const service of Object.keys(SERVICES)) {
    try { docker("image", "inspect", image(service)); } catch { log(`pulling ${service}`); docker("pull", "-q", image(service)); }
  }

  // nginx starts last and doesn't restart by itself, so without it the stack is new, was stopped, or the laptop restarted.
  if (!docker("ps", "-q", "--filter", `label=com.docker.compose.project=${PROJECT}`, "--filter", "label=com.docker.compose.service=cdn")) {
    log("not running: starting everything");
    compose("up", "-d", "--wait", "--scale", `main-service=${SERVICES["main-service"]}`);
  } else {
    // Old and new run side by side for a while, so they must understand each other and the same database (see the notes).
    for (const service of Object.keys(SERVICES)) await roll(service);
    compose("exec", "-T", "cdn", "nginx", "-s", "reload");   // a changed nginx.conf; keeps open connections
  }
  writeFileSync(HISTORY, JSON.stringify([...history(), { tag, at: new Date().toISOString() }], null, 2));
  log(`${tag} is live: http://localhost:8090`);
}

async function roll(service) {
  const wanted = docker("image", "inspect", "-f", "{{.Id}}", image(service));
  const old = instances(service).filter((i) => i.imageId !== wanted);
  const missing = () => SERVICES[service] - (instances(service).length - old.length);   // new instances still to start
  if (!old.length && missing() <= 0) return log(`${service}: no change`);
  let canary = service === "main-service";
  while (old.length || missing() > 0) {
    if (missing() > 0) await add();
    const leaving = old.shift();
    if (leaving) {
      log(`${service}: stopping ${leaving.name}`);
      remove(leaving);
    }
  }

  async function add() {
    const before = new Set(instances(service).map((i) => i.id));
    // --no-recreate: the old instances stay as they are; only the added one gets the new image.
    compose("up", "-d", "--no-deps", "--no-recreate", "--scale", `${service}=${before.size + 1}`, service);
    const added = instances(service).find((i) => !before.has(i.id));
    log(`${service}: started ${added.name}`);
    const problem = (await unhealthy(added)) ?? (canary ? await canaryProblem(added) : null);
    if (problem) {
      const lines = docker("logs", "--tail", "200", added.name).split("\n").filter((l) => /ERROR|WARN|Caused by/.test(l)).slice(-4);
      if (lines.length) console.log(lines.map((l) => `    ${l.trim().slice(0, 200)}`).join("\n"));
      remove(added);
      const now = [...new Set(instances("main-service").map((i) => i.image.split(":").pop()))].join(", ");
      const last = history().at(-1)?.tag;
      fail(`${service} rolled back: ${problem}. main-service runs ${now}`
        + (service === "main-service" ? "" : `, so undo the rest: node scripts/deploy.mjs ${last}`));
    }
    if (!canary) await sleep(6000);   // everyone asks for addresses again within 5 s; until then they know only the old one
    canary = false;
  }
}

function instances(service) {
  const ids = docker("ps", "-aq", "--filter", `label=com.docker.compose.project=${PROJECT}`, "--filter", `label=com.docker.compose.service=${service}`);
  return ids ? JSON.parse(docker("inspect", ...ids.split("\n"))).map((c) => ({ id: c.Id, name: c.Name.slice(1), image: c.Config.Image, imageId: c.Image })) : [];
}

/** SIGTERM first: the services then finish what they're doing; main-service also drains (DrainBeforeShutdown). */
function remove(instance) {
  docker("stop", "--timeout", "40", instance.name);
  docker("rm", instance.name);
}

async function unhealthy({ name }) {
  for (const end = Date.now() + 120_000; Date.now() < end; await sleep(1000)) {
    const state = JSON.parse(docker("inspect", name))[0];
    if (state.State.Health?.Status === "healthy") return null;
    if (state.RestartCount > 0 || state.State.Status === "exited") return "it crashes at start";
  }
  return "it didn't become healthy within 2 minutes";
}

/** Healthy only means "started". So: does it answer real pages, and how many of the users' requests does it fail? */
async function canaryProblem({ name }) {
  const get = (path) => docker("exec", name, "timeout", String(SLOW_SECONDS), "wget", "-qO-", `http://localhost:8080${path}`);
  const count = (tags = "") => {
    try { return JSON.parse(get(`/actuator/metrics/http.server.requests${tags}`)).measurements.find((m) => m.statistic === "COUNT").value; } catch { return 0; }   // none yet
  };
  log(`main-service: watching ${name} for ${CANARY_SECONDS} s with real traffic`);
  for (const end = Date.now() + CANARY_SECONDS * 1000; Date.now() < end; await sleep(2000)) {
    try {
      const match = JSON.parse(get("/api/v1/matches?size=1")).items[0]?.id;
      if (match) for (const page of ["", "/prices", "/seat-status"]) get(`/api/v1/matches/${match}${page}`);
    } catch (e) {
      return e.status === 143 || e.status === 124 ? `a simple page takes more than ${SLOW_SECONDS} s` : `a simple page fails: ${String(e.stderr || e.message).trim()}`;
    }
    const errors = count("?tag=outcome:SERVER_ERROR"), all = count();
    if (errors >= 3 && errors / all > MAX_ERROR_SHARE) return `it failed ${errors} of ${all} requests`;
  }
  log(`main-service: ${name} is fine (${count()} requests, ${count("?tag=outcome:SERVER_ERROR")} failed)`);
  return null;
}

function fail(why) {
  console.error(`✘ ${String(why).trim()}`);
  process.exit(1);
}
