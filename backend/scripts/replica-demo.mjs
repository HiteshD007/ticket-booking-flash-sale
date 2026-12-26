// The read replica: an old answer, a replica that dies, and what synchronous replication would cost. Compose only.
//   node scripts/replica-demo.mjs
import { execFileSync } from "node:child_process";

const API = "http://localhost:8090/api/v1", MATCH = "00000000-0000-0000-0000-00000000b001";
const PRIMARY = "ticketing-postgres-1", REPLICA = "ticketing-postgres-replica-1";
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const docker = (...args) => execFileSync("docker", args, { encoding: "utf8", stdio: "pipe" });
const sql = (server, query) => docker("exec", server, "psql", "-U", "ticketing", "-d", "ticketing", "-Atc", query).trim();
const seconds = (since) => `${((Date.now() - since) / 1000).toFixed(1)} s`;

/** The random parameter gets past nginx's cache. */
const read = async () => {
  const r = await fetch(`${API}/matches/${MATCH}?x=${Math.random()}`);
  return { status: r.status, team: r.ok ? (await r.json()).homeTeam : null };
};

async function oldAnswer() {
  console.log("\n1. The replica falls behind (replay paused)");
  const before = sql(PRIMARY, `SELECT home_team FROM matches WHERE id = '${MATCH}'`);
  sql(REPLICA, "SELECT pg_wal_replay_pause()");
  try {
    sql(PRIMARY, `UPDATE matches SET home_team = 'Renamed' WHERE id = '${MATCH}'`);
    const changed = Date.now();
    console.log(`  renamed on the primary; readers see: ${(await read()).team}`);
    while ((await read()).team !== "Renamed" || (await read()).team !== "Renamed") {   // twice: two instances decide separately
      if (Date.now() - changed > 30_000) throw new Error("still the old name");
      await sleep(200);
    }
    console.log(`  after ${seconds(changed)} readers see: Renamed (too far behind, so the primary answers)`);
  } finally {
    sql(PRIMARY, `UPDATE matches SET home_team = '${before.replaceAll("'", "''")}' WHERE id = '${MATCH}'`);
    sql(REPLICA, "SELECT pg_wal_replay_resume()");
  }
}

async function replicaDies() {
  console.log("\n2. The replica dies under load (40 readers)");
  await sleep(4000);   // in use again
  const results = [], end = Date.now() + 12_000;
  setTimeout(() => execFileSync("docker", ["kill", REPLICA], { stdio: "pipe" }), 4000);
  try {
    await Promise.all(Array.from({ length: 40 }, async () => {
      while (Date.now() < end) {
        const start = performance.now(), { status } = await read();
        results.push({ status, ms: performance.now() - start });
        await sleep(20);
      }
    }));
  } finally {
    docker("start", REPLICA);
  }
  const slowest = Math.round(Math.max(...results.map((r) => r.ms)));
  const statuses = Object.entries(Object.groupBy(results, (r) => r.status)).map(([s, l]) => `${l.length} × ${s}`).join(", ");
  console.log(`  ${statuses}; slowest ${slowest} ms`);
}

async function syncCost() {
  console.log("\n3. What waiting for the replica would cost (one-row transactions, 8 connections, 5 s each)");
  while (sql(PRIMARY, "SELECT count(*) FROM pg_stat_replication WHERE state = 'streaming'") !== "1") await sleep(500);
  sql(PRIMARY, "CREATE TABLE IF NOT EXISTS sync_demo (id bigserial, at timestamptz DEFAULT now())");
  const run = (what) => {
    const out = docker("exec", PRIMARY, "sh", "-c",
      "echo 'INSERT INTO sync_demo DEFAULT VALUES;' > /tmp/one.sql && pgbench -n -U ticketing -d ticketing -f /tmp/one.sql -c 8 -j 4 -T 5 2>/dev/null");
    console.log(`  ${what.padEnd(28)} ${out.match(/latency average = ([\d.]+)/)[1]} ms per commit, ${Math.round(out.match(/tps = ([\d.]+)/)[1])} per second`);
  };
  try {
    run("asynchronous (what we use)");
    sql(PRIMARY, "ALTER SYSTEM SET synchronous_standby_names = '*'");
    sql(PRIMARY, "SELECT pg_reload_conf()");
    await sleep(1000);
    run("synchronous");
    docker("stop", REPLICA);
    let blocked = false;
    try {
      execFileSync("docker", ["exec", PRIMARY, "timeout", "3", "psql", "-U", "ticketing", "-d", "ticketing", "-c", "INSERT INTO sync_demo DEFAULT VALUES"], { stdio: "pipe" });
    } catch { blocked = true; }
    console.log(`  synchronous, replica stopped: ${blocked ? "the write hangs (gave up after 3 s)" : "the write went through"}`);
  } finally {
    sql(PRIMARY, "ALTER SYSTEM RESET synchronous_standby_names");
    sql(PRIMARY, "SELECT pg_reload_conf()");
    docker("start", REPLICA);
    sql(PRIMARY, "DROP TABLE sync_demo");
  }
}

await oldAnswer();
await replicaDies();
await syncCost();
