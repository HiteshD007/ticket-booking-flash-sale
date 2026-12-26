// "Someone deleted all bookings": restore to the moment before, into a throwaway server.
//   node scripts/restore-drill.mjs
// Works on a copy of the bookings (table restore_drill), so your data stays as it is.
import { execFileSync } from "node:child_process";

const PRIMARY = "ticketing-postgres-1", RESTORED = "ticketing-restore-drill";
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const docker = (...args) => execFileSync("docker", args, { encoding: "utf8", stdio: "pipe" }).trim();
const sql = (server, query) => docker("exec", server, "psql", "-U", "ticketing", "-d", "ticketing", "-Atc", query);
const backup = (kind) => console.log(`${kind === "full" ? "full backup       " : "incremental backup"} ${docker("exec", PRIMARY, "sh", "/scripts/backup.sh", kind)}`);
const count = (server) => sql(server, "SELECT count(*) || ' bookings, ' || coalesce(sum(total_amount), 0) || ' INR' FROM restore_drill");

try {
  sql(PRIMARY, "DROP TABLE IF EXISTS restore_drill");
  backup("full");
  sql(PRIMARY, "CREATE TABLE restore_drill AS SELECT * FROM bookings");
  backup("incr");
  // After the last backup: only the WAL archive has this one.
  sql(PRIMARY, `INSERT INTO restore_drill (id, user_id, match_id, status, total_amount, created_at)
    VALUES (gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), 'CONFIRMED', 1500, now())`);
  const before = count(PRIMARY);
  await sleep(1500);
  const target = sql(PRIMARY, "SELECT to_char(now() AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS.US+00')");
  await sleep(1500);
  console.log(`before            ${before}`);

  sql(PRIMARY, "DELETE FROM restore_drill");
  console.log(`after the mistake ${count(PRIMARY)}`);

  // In real life the last WAL file is archived within a minute (archive_timeout). Here we ask for it.
  const wal = sql(PRIMARY, "SELECT pg_walfile_name(pg_switch_wal())");
  while (docker("exec", PRIMARY, "sh", "-c", `test -f /backups/wal/${wal}.gz && echo yes || echo no`) !== "yes") await sleep(300);

  const start = Date.now();
  docker("run", "-d", "--name", RESTORED, "-e", "POSTGRES_PASSWORD=secret", "-e", `TARGET_TIME=${target}`,
    // Only the backups, read-only. Not --volumes-from: that would include the live data folder.
    "-v", "ticketing_pgbackups:/backups:ro", "-v", `${import.meta.dirname}/../../infra/postgres:/scripts:ro`, "--entrypoint", "sh", "postgres:18", "/scripts/restore.sh");
  let ready = false;
  while (!ready) {
    if (docker("inspect", "-f", "{{.State.Running}}", RESTORED) !== "true") throw new Error(execFileSync("sh", ["-c", `docker logs ${RESTORED} 2>&1`], { encoding: "utf8" }));
    try { ready = sql(RESTORED, "SELECT pg_is_in_recovery()") === "f"; } catch { /* still starting */ }
    if (!ready) await sleep(300);
  }
  const after = count(RESTORED);
  console.log(`restored to ${target.slice(11, 19)} UTC in ${((Date.now() - start) / 1000).toFixed(1)} s: ${after}  ${after === before ? "✔ nothing lost" : "✘ DIFFERENT"}`);
  if (after !== before) process.exitCode = 1;
} finally {
  try { docker("rm", "-f", "-v", RESTORED); } catch { /* never started */ }
  sql(PRIMARY, "DROP TABLE IF EXISTS restore_drill");
}
