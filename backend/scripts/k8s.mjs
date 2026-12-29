// Runs the system on a local Kubernetes cluster: http://localhost:8090. Needs Docker, kubectl and k3d.
//   node scripts/k8s.mjs up <commit id>   the images CI published for a commit; also updates or rolls back a running cluster
//   node scripts/k8s.mjs up dev           the images built here (docker compose --profile app build)
//   node scripts/k8s.mjs stop | delete    delete removes the cluster; the databases' data stays
// Outside the cluster, in Compose: databases, RabbitMQ, the payment company and nginx (D-062).
import { execFileSync } from "node:child_process";
import { mkdirSync, writeFileSync } from "node:fs";
import { createSecrets } from "./secrets.mjs";

const REGISTRY = process.env.REGISTRY ?? "ghcr.io/hiteshd007/ticket-booking-flash-sale";
const CLUSTER = "ticketing", NODE = `k3d-${CLUSTER}-server-0`, NAMESPACE = "ticketing";
const BACKEND = `${import.meta.dirname}/..`, K8S = `${BACKEND}/../k8s`;
const OUTSIDE = ["postgres", "postgres-replica", "redis", "rabbitmq", "fake-gateway"];
const SERVICES = ["main-service", "payment-service", "notification-service", "auth-service", "api-gateway", "frontend"];
/** Per service: property name (= file name in the pod) → file in backend/secrets. As in compose.deploy.yaml. */
const SECRETS = {
  "main-service": { "spring.datasource.password": "db-main", "spring.data.redis.password": "redis", "spring.rabbitmq.password": "rabbitmq" },
  "payment-service": { "spring.datasource.password": "db-payment", "spring.rabbitmq.password": "rabbitmq",
    "payment.gateway.api-key": "payment-api-key", "payment.gateway.webhook-secret": "payment-webhook" },
  "notification-service": { "spring.datasource.password": "db-notification", "spring.rabbitmq.password": "rabbitmq" },
  "auth-service": { "spring.datasource.password": "db-auth", "spring.data.redis.password": "redis", "auth.private-key": "jwt-key.pem" },
  "api-gateway": { "spring.data.redis.password": "redis" },
};

const run = (cmd, args, input) => execFileSync(cmd, args, { encoding: "utf8", input, stdio: "pipe", maxBuffer: 1e8, env: { ...process.env, TAG: "unused" } }).trim();
const docker = (...args) => run("docker", args);
const kubectl = (args, input) => run("kubectl", ["--context", `k3d-${CLUSTER}`, ...args], input);
const compose = (...args) => docker("compose", "--project-directory", BACKEND, ...["compose.yaml", "compose.deploy.yaml", "compose.k8s.yaml"].flatMap((f) => ["-f", `${BACKEND}/${f}`]), "--profile", "app", ...args);
const log = (text) => console.log(`${new Date().toTimeString().slice(0, 8)}  ${text}`);
const fail = (why) => { console.error(`✘ ${String(why).trim()}`); process.exit(1); };

const [command, tag] = process.argv.slice(2);
try {
  if (command === "up" && /^[\w.-]+$/.test(tag ?? "")) up();
  else if (command === "stop") { run("k3d", ["cluster", "stop", CLUSTER]); compose("stop"); }
  else if (command === "delete") { if (cluster()) run("k3d", ["cluster", "delete", CLUSTER]); compose("down"); }   // in this order: the cluster uses Compose's network
  else fail("usage: node scripts/k8s.mjs up <commit id | dev>  |  stop  |  delete");
} catch (e) {
  fail(e.code === "ENOENT" ? `${e.path} isn't installed, or this terminal was opened before it was` : e.stderr || e.message);
}

function cluster() { return JSON.parse(run("k3d", ["cluster", "list", "-o", "json"])).find((c) => c.name === CLUSTER); }

function up() {
  for (const project of ["ticketing", "ticketing-prod"]) {
    if (docker("ps", "-q", "--filter", `label=com.docker.compose.project=${project}`)) fail(`${project} is running and uses the same ports. Stop it first: docker compose -p ${project} stop`);
  }
  const created = createSecrets();
  if (created.length) log(`created ${created.length} secrets in backend/secrets`);
  log("starting the databases and RabbitMQ (Compose)");
  compose("up", "-d", "--wait", ...OUTSIDE);

  const existing = cluster();
  if (!existing) {
    log("creating the cluster (the first time also downloads k3s)");
    run("k3d", ["cluster", "create", "--config", `${K8S}/cluster.yaml`]);
  } else if (!existing.serversRunning) {
    log("starting the cluster");
    run("k3d", ["cluster", "start", CLUSTER]);
  }
  kubectl(["apply", "-f", `${K8S}/traefik.yaml`, "-f", `${K8S}/apps/namespace.yaml`]);
  for (const [service, files] of Object.entries(SECRETS)) {
    const yaml = kubectl(["create", "secret", "generic", service, "-n", NAMESPACE, "--dry-run=client", "-o", "yaml",
      ...Object.entries(files).map(([key, file]) => `--from-file=${key}=${BACKEND}/secrets/${file}`)]);
    kubectl(["apply", "-f", "-"], yaml);
  }

  const images = tag === "dev" ? importLocalImages() : SERVICES.map((name) => ({ name, newName: `${REGISTRY}/${name}`, newTag: tag }));
  mkdirSync(`${K8S}/.generated`, { recursive: true });
  writeFileSync(`${K8S}/.generated/kustomization.yaml`, JSON.stringify({ resources: ["../apps"], images }, null, 2));   // JSON is YAML too
  log(`applying k8s/apps with version ${tag}`);
  kubectl(["apply", "-k", `${K8S}/.generated`]);
  compose("up", "-d", "--no-deps", "cdn");

  const broken = SERVICES.filter((s) => {
    try { kubectl(["rollout", "status", `deployment/${s}`, "-n", NAMESPACE, "--timeout=240s"]); log(`${s}: ready`); return false; }
    catch { return true; }
  });
  if (broken.length) {
    console.log(kubectl(["get", "pods", "-n", NAMESPACE]));
    fail(`not ready: ${broken.join(", ")}. Where an older version ran, it still does. Why: kubectl logs -n ${NAMESPACE} deploy/<service>; `
      + `back to it: kubectl rollout undo -n ${NAMESPACE} deploy/<service>`);
  }
  log(`${tag} is live: http://localhost:8090`);
}

/** The cluster can't see Docker's images. The image id becomes the tag, so a new build is a new version. */
function importLocalImages() {
  const inCluster = docker("exec", NODE, "crictl", "images", "-o", "json");
  const images = SERVICES.map((name) => {
    const newTag = `dev-${docker("image", "inspect", "-f", "{{.Id}}", `ticketing/${name}:dev`).replace("sha256:", "").slice(0, 12)}`;
    docker("tag", `ticketing/${name}:dev`, `ticketing/${name}:${newTag}`);
    return { name, newName: `ticketing/${name}`, newTag };
  });
  const missing = images.map((i) => `${i.newName}:${i.newTag}`).filter((i) => !inCluster.includes(i));
  if (missing.length) {
    log(`copying ${missing.length} images into the cluster`);
    run("k3d", ["image", "import", "-c", CLUSTER, ...missing]);
  }
  return images;
}
