// Creates the deployment's secrets in backend/secrets/ (ignored by git). Never overwrites one that exists.
//   node scripts/secrets.mjs        (deploy.mjs calls it too)
// Changing one: database passwords: delete the file, run this, restart postgres and the service. RabbitMQ keeps its
// first password in its volume. A new jwt-key logs nobody out, but access tokens stop working for a moment.
import { generateKeyPairSync, randomBytes } from "node:crypto";
import { chmodSync, existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";

const DIR = `${import.meta.dirname}/../secrets`;

export function createSecrets() {
  mkdirSync(DIR, { recursive: true, mode: 0o700 });   // the folder is closed; the files are readable, because the
  chmodSync(DIR, 0o700);                              // services in the containers don't run as root
  const created = [];
  const add = (name, value) => {
    if (existsSync(`${DIR}/${name}`)) return;
    writeFileSync(`${DIR}/${name}`, value(), { mode: 0o644 });
    created.push(name);
  };
  const password = () => randomBytes(24).toString("base64url");
  for (const name of ["db-admin", "db-main", "db-auth", "db-payment", "db-notification", "db-replicator", "redis", "rabbitmq",
    "payment-api-key", "payment-webhook"]) add(name, password);
  add("rabbitmq.conf", () => `default_user = ticketing\ndefault_pass = ${readFileSync(`${DIR}/rabbitmq`, "utf8")}\n`);
  add("jwt-key.pem", () => generateKeyPairSync("rsa", { modulusLength: 2048 }).privateKey.export({ type: "pkcs8", format: "pem" }));
  return created;
}

if (process.argv[1] === import.meta.filename) {
  const created = createSecrets();
  console.log(created.length ? `created in backend/secrets: ${created.join(", ")}` : "all secrets exist already");
}
