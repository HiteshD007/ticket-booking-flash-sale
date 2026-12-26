// Runs infra/postgres/labs/partitioning.sql in a throwaway Postgres (3 million rows, about a minute).
//   node scripts/partition-lab.mjs
import { execFileSync } from "node:child_process";

const LAB = "ticketing-partition-lab";
execFileSync("docker", ["run", "-d", "--rm", "--name", LAB, "-e", "POSTGRES_PASSWORD=secret", "--shm-size", "512m",
  "-v", `${import.meta.dirname}/../../infra/postgres/labs:/labs:ro`, "postgres:18"], { stdio: "pipe" });
try {
  // Over TCP: the image's temporary setup server listens only on the socket.
  execFileSync("docker", ["exec", LAB, "sh", "-c", "until pg_isready -q -h 127.0.0.1; do sleep 0.5; done"]);
  execFileSync("docker", ["exec", LAB, "psql", "-U", "postgres", "-f", "/labs/partitioning.sql"], { stdio: "inherit" });
} finally {
  execFileSync("docker", ["rm", "-f", "-v", LAB], { stdio: "pipe" });
}
