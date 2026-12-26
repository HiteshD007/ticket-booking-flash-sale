# Phase 11: Database Scaling (plan + build log + concepts)

## Proposed plan (approved 2026-12-26)

**Already there:** indexes, short transactions, Redis and CDN caching, one Postgres server with a database per service.

**What's missing:**
- **Pools:** every service uses the default settings. When all 10 connections are busy, a request waits up to 30 s, but the API gateway gives up after 10 s.
- **Copies:** there is no second copy of the data and no backup. If the disk dies, every booking is lost.
- **Admin sales stats (A5):** due in this phase, not built yet.

### What I'll build

| # | Where | Change |
| --- | --- | --- |
| 1 | all services with a database | **Set pool sizes and a 2 s wait limit**, then answer 503. A script compares pool sizes under load to pick main-service's. |
| 2 | `compose.yaml` | **A streaming read replica**, a live copy of the whole Postgres server. |
| 3 | main-service | **Selected reads go to the replica** (table below). If it's down or more than 5 s behind, they use the primary. |
| 4 | main-service | **A5:** `GET /api/v1/admin/matches/{id}/stats` with seats sold and revenue, in total and per block, read from the replica. |
| 5 | `infra/postgres` | **Backups:** full, incremental and continuous WAL archiving. **Restore drill:** delete bookings "by accident", then restore to just before that in a separate container. |
| 6 | SQL lab, separate tables | **Partitioning:** millions of generated bookings, with and without partitions. Compares query plans and removing old data. |
| 7 | demo and tests | Pause replication to show a stale read, stop the replica under load, and test the routing. |

### Which reads go where

| Read | From | Why |
| --- | --- | --- |
| Match list, match details, stats, older history pages | replica | a slightly old answer does no harm |
| Checkout, payment, one booking, first history page | primary | users must see what they just did (D-014) |
| Seat status | primary | a sold seat could look free: its Redis hold is gone, but the replica doesn't have the sale yet |
| Prices, stadium layout | primary | an old answer would then be cached, the layout for days |

### Decisions to approve

- **D-051: Mark replica reads explicitly with an annotation.** Sending every `readOnly` transaction there is less work, but it would include the booking page right after paying.
- **D-052: Asynchronous replication.** With only one replica, synchronous mode blocks bookings whenever that replica is down. **The cost:** if the primary's disk dies, the last moments of bookings can be lost, so N5 (RPO = 0) isn't fully met. Meeting it safely needs two replicas in synchronous mode. I'll measure how much slower that makes commits.
- **D-053: No partitioning or sharding of the real tables.** We estimated about 8.5 GB in 5 years, which one server handles easily. Partitioning `bookings` by date would also break the unique idempotency key, because a unique constraint must include the partition column. Sharding is covered in the notes, including the choice of `match_id` or `user_id` as the key.
- **D-054: Postgres's own backup tools.** pgBackRest is the better choice in production, but it hides the steps you want to learn.

**Not included:** automatic failover, PgBouncer (we have few instances, so few connections), and copying backups to another machine. On this laptop, the replica and the backups share one disk with the primary, so they show how it works but don't protect against losing that disk.

**Order:** 1 → 2 → 3 → 4 → 5 → 6 → 7, with tests at each step. Then the notes (this plan first, word for word), the decisions, the run guide and `CONTEXT.md`.

## Build log ✅ (2026-12-26)

### What was built

| Step | Where | Details |
| --- | --- | --- |
| 1 | `application.yaml` of each service | Pools: main 20 per instance (measured), auth 10, payment 10, notification 5. After 2 s without a free connection: 503 `DATABASE_BUSY`. |
| 2 | `compose.yaml`, `infra/postgres/replica.sh` | `postgres-replica` (port 5434) copies the primary on its first start, then streams its log. |
| 3 | `common/replica/` (main-service) | `@FromReplica` on a method. `ReplicaMonitor` measures the lag every second. A replica read that fails is repeated on the primary. |
| 4 | `SalesStats…` (booking module) | One SQL query with a join, on the replica. |
| 5 | `infra/postgres/backup.sh`, `restore.sh`, `scripts/restore-drill.mjs` | The log is archived at least once a minute while there are writes. |
| 6 | `infra/postgres/labs/partitioning.sql` | Runs in a throwaway server, so it doesn't bloat the real one. |
| 7 | `scripts/replica-demo.mjs`, `scripts/pool-bench.mjs`, `ReplicaTest` | The test runs a real primary and replica with the scripts from Compose. |

**Different from the plan:** the restore drill deletes a *copy* of the bookings, so it never puts real data at risk.

### Measured

| Pool size (one instance, 200 users) | Requests/s | Half within | 99% within |
| --- | --- | --- | --- |
| 2 | 324 | 509 ms | 1,495 ms |
| 5 | 602 | 280 ms | 979 ms |
| 10 (default) | 899 | 190 ms | 735 ms |
| **20 (chosen)** | **1,107** | **165 ms** | **476 ms** |
| 50 | 1,004 | 184 ms | 510 ms |

One run per size on one laptop, so 20 and 50 are close to equal. 20 wins because it also uses fewer of Postgres's 100 connections.

| Other | Result |
| --- | --- |
| Replica killed under load (40 readers) | 0 of 3,569 reads failed, slowest 0.7 s |
| Replica falls behind | readers see the old name for about 5 s, then the primary answers |
| Commit, asynchronous / synchronous | 2.4 ms / 4.1 ms, and 3,316 / 1,948 commits per second |
| Synchronous, replica stopped | writes hang |
| Restore to one second before the mistake | 4 s, nothing lost (a small database) |
| Partitions | one month's revenue 191 → 9 ms; one user's history 0.7 → 3.2 ms |

### Problems found

| Problem | Cause | Fix |
| --- | --- | --- |
| First pool comparison: 376 requests/s with 10 connections, and 50 looked best | It measured a JVM that was still warming up: the database was idle, the app used 10 CPU cores | 60 s of warm-up per size |
| The restore server could see the live data folder | `--volumes-from` passes on every volume. It was read-only, so nothing happened | mount only the backups |
| A replica that was away too long couldn't have been copied again | its old slot is unusable by then | the replica makes a new slot each time it copies |
| `connection-timeout: 2s` stopped the app from starting | Hikari wants a number in ms | `2000` |

**Known limits:** backups run only when you start them. Replica and backups are on the same disk as the primary. If the primary dies, someone has to switch over by hand.

## Concepts

### Connection pool size

**What:** the pool limits how many queries run at once. A query is work for a CPU core or the disk, so beyond a point more connections only wait for each other.
**Where:** `spring.datasource.hikari` in each `application.yaml`; the table above.
**Interview:** start near CPU cores × 2 and measure. All pools together must stay under `max_connections`, also during a deployment, when old and new instances run side by side. Many instances: PgBouncer. What uses up a pool? Slow calls inside a transaction, not just many users.

### Fail fast when the pool is empty

**What:** wait briefly for a connection, then say "try again".
**Where:** 2 s, then 503 `DATABASE_BUSY` (`GlobalExceptionHandler`).
**Interview:** with 30 s, requests wait for a caller that gave up after 10. The queue grows, and the server works for nobody.

### Streaming replication

**What:** the primary writes each change to its log (WAL) first. The replica receives that log and repeats it.
**Where:** `postgres-replica`.
**Interview:** physical (the whole server, byte for byte) or logical (chosen tables, also between versions). A replication slot keeps the log until the replica has read it: without a limit, a dead replica fills the primary's disk (`max_slot_wal_keep_size`).

### Synchronous or asynchronous

**What:** does a commit wait until the replica has it too?
**Where:** asynchronous, D-052.
**Interview:** asynchronous can lose the last moments. Synchronous costs a round trip per commit, and with one replica its failure stops all writes. The usual answer: two replicas, wait for any one (`ANY 1 (a, b)`). Postgres can also decide per transaction (`synchronous_commit`), e.g. only for bookings.

### Read/write splitting

**What:** writes go to the primary, some reads to replicas.
**Where:** `@FromReplica`, `ReplicaRoutingConfig`.
**Interview:** it scales reads only: every replica still repeats every write. The connection is chosen when the transaction starts, so the choice must come before `@Transactional`. If the replica fails, its reads fall on the primary: can it carry them?

### Replication lag and read-your-writes

**What:** a replica is a little behind, so users may not see what they just did.
**Where:** the first history page and the booking page read the primary.
**Example:** seat status can't use the replica. After a sale the Redis hold is removed at once, and until the replica has the sale, the seat looks free.
**Interview:** other ways: read from the primary for a few seconds after a write, or wait until the replica has reached the write's log position.

### Measuring lag

**What:** compare positions in the log, not clocks.
**Where:** `ReplicaMonitor`.
**Interview:** "time since the last replayed transaction" also grows when nobody writes. And a replica that's cut off thinks it's up to date.

### Partitioning

**What:** one table, split into pieces inside one server, e.g. by month.
**Where:** the lab; not in our tables (D-053).
**Interview:** good for queries that filter by the partition column (only those pieces are read) and for removing old data (drop a piece). Bad for other queries, and every unique key must contain the partition column. Range (time), list (country) or hash (even spread).

### Sharding and the shard key

**What:** the data is split over several servers, each with its own part. The only one of these that scales writes.
**Where:** not built: 8.5 GB in 5 years.
**Interview, for our bookings:**

| Key | Good | Bad |
| --- | --- | --- |
| `match_id` | a checkout touches one shard, so it stays one transaction | a big final overloads one shard; a user's history asks all shards |
| `user_id` | history and even load | the seats of one match are spread out: checkout becomes a distributed transaction |

We'd pick `match_id`, because checkout must be correct, plus a copy of the bookings by user for the history, kept up to date with events. The hot match is handled by Redis and the waiting room. Try first: better queries, caching, a bigger server, replicas, moving a service's data out.

### Vertical or horizontal scaling

**What:** a bigger server, or more servers.
**Interview:** bigger is simpler and gets you far, but has a ceiling and is a single point of failure. App servers scale out easily because they store nothing; databases don't.

### Backups and point-in-time recovery

**What:** full = everything; incremental = what changed since the last one; the WAL archive = every change in between. Full + incremental + archive = any second.
**Where:** `backup.sh`, `restore.sh`, demo 14.
**Interview:** a replica is not a backup: it repeats the wrong `DELETE` at once. RPO = how much you can lose (here up to a minute, `archive_timeout`), RTO = how long the restore takes. Keep 3 copies, on 2 kinds of storage, 1 elsewhere. A backup nobody has restored is only a hope.

### Benchmarks and warm-up

**What:** Java compiles hot code while it runs, so a fresh instance is slow.
**Where:** `pool-bench.mjs`; the first problem above.
**Interview:** warm up, change one thing at a time, and check which part is really busy before believing a number. It also matters in production: a new instance shouldn't get full traffic at once.

## ⏸ Resume here

Phase 11 is built and waiting for the user's review (so is Phase 10). PLAN.md items the user may tick: all 5 Phase 11 items.
**Next:** propose the Phase 12 plan (see `../PLAN.md`) and wait for approval. Copy the approved plan into its notes, as above.
