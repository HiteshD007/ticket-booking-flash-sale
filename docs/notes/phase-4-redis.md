# Phase 4: Redis (build log + concepts)

> Build-first mode. **Concepts** = study list for after the project and for interviews:
> what it is · where it's used here · interview angles.

## Build log

### Redis holds, caching, Pub/Sub, leaderboard, lock ✅ (2026-12-23)

- **Holds:** `redis` is the default `booking.lock-strategy`. `hold-seats.lua` takes all seats or none; `release-seats.lua` deletes only the booking's own holds. The Postgres strategies still work.
- **Confirm** takes seats that are AVAILABLE (Redis hold) or HELD by this booking (Postgres hold). If it can't get every seat, it gives back the ones it did get, and the booking FAILS.
- **Side effects wait for the DB:** `TxCallbacks` drops holds, publishes and counts sales after the commit; a rollback releases the holds.
- **Admin blocking** skips seats in someone's checkout.
- **Redis client:** 1 s timeout, reject commands while disconnected, reconnect at least every 2 s. The app also starts without Redis.
- **Compose:** `maxmemory 256mb` + `noeviction`.

**Changed from the plan:**

| Plan | Built | Why |
| --- | --- | --- |
| Pub/Sub **evicts** the seat-status cache | It **patches** the cached bytes | At flash-sale rates, evicting on every hold would reload every seat from Postgres hundreds of times a second, exactly at the peak. |
| Redis hold → Postgres check → insert booking | Insert booking → Redis hold → Postgres check | Keeps one flow for all strategies (the Postgres ones need the booking row first, for the FK). Cost: a losing buyer still does one INSERT + rollback. Revisit if Phase 14 shows it matters. |

**Race test** (50 buyers, 1 seat): `redis` has 1 winner and 49 × 409, like the other safe strategies.

**Comparison** (60 users × 2 seats from 20 hot seats, 16 threads, one laptop):

| Strategy | OK | 409 | Total ms | p95 ms |
| --- | --- | --- | --- | --- |
| conditional | 9 | 51 | 176 | 96 |
| pessimistic | 9 | 51 | 195 | 103 |
| optimistic | 10 | 50 | 206 | 82 |
| redis | 9 | 51 | 268 | 147 |

Redis isn't faster here: it adds a network hop, and at this scale nobody queues on row locks. It was also the last to run, once. The expected gain is under heavy contention, which only Phase 14 can show.

**Outage test** (real app, Redis container stopped for ~12 s):

| | Result |
| --- | --- |
| Checkout while Redis is down | 503 `HOLDS_UNAVAILABLE` in ~50 ms (2 s before the client settings above) |
| Match list, prices, seat status | 200 (from Postgres; held seats look free) |
| Redis back | Checkout works after ~2.5 s; earlier holds are still there (AOF) |

## Plan (approved 2026-12-23)

1. **Seat holds in Redis (D-006):** `RedisHoldStrategy` = the new default. One Lua script, all-or-nothing:
   per-seat key `hold:{matchId}:{seatIndex}` = bookingId with a TTL, plus a ZSET `holds:{matchId}` (score = expiry time).
   Postgres keeps only BOOKED/BLOCKED; confirm = conditional UPDATE (D-006); rollback → compensating Redis release.
2. **Seat-status:** Postgres base + the live holds from the ZSET → HELD. Micro-cache 1 s per instance (Caffeine) with request coalescing (D-008).
3. **Prices:** cache-aside in Redis (`@Cacheable`, TTL 10 s), evicted when an admin changes prices or sales.
4. **HTTP cache headers:** layout `immutable` (versioned URL), prices 10 s, match list/detail 60 s, seat-status 1 s.
5. **Pub/Sub:** seat deltas (`42 → HELD`) published on hold/release/confirm; a subscriber evicts the seat-status micro-cache on every instance (Phase 6 WebSockets reuse the channel).
6. **ZSET hands-on:** top-selling matches leaderboard (`ZINCRBY` on confirm) → `GET /matches/top`.
7. **Distributed lock:** `SET NX PX` + Lua compare-and-delete, used so only one instance runs the expiry sweep.
8. **Redis config:** AOF everysec (already set) + `maxmemory-policy noeviction` (holds must never be evicted).
9. **Tests:** Lua hold race test (same 50-buyers test with `redis`), compensation on rollback, cache eviction, Pub/Sub, leaderboard; the comparison table gets a `redis` row.

## Concepts

### Seat hold in Postgres (Phase 3, how it works now)

**What:** the hold is a row state: `match_seats.status = 'HELD'` + `booking_id` → the pending booking. Its expiry is that booking's `expires_at` (D-018).
**Flow** (`BookingWriter.create`, one transaction):
1. Insert the booking: `PENDING_PAYMENT`, `expires_at = now + 10 min`.
2. `UPDATE match_seats SET status='HELD', booking_id=? WHERE … AND status='AVAILABLE'` (rows locked in id order). Fewer rows than seats → roll back → 409.
3. Commit: the booking and its held seats appear together, or not at all.
- **Release:** `HELD → AVAILABLE WHERE booking_id = ?`. **Expiry:** the sweeper does the same every 15 s. **Confirm:** `HELD → BOOKED WHERE booking_id = ? AND status = 'HELD'`.

**Why move it:** every checkout attempt writes and locks hot rows in the main DB. In a flash sale (thousands of attempts per second on the same few hundred seats), the attempts queue on row locks while holding DB connections, and the pool (10) runs out. It also needs a sweeper to free seats.

### Seat hold in Redis (Phase 4, D-006)

**What:** the hold moves to Redis; Postgres stores only the final outcome (BOOKED/BLOCKED).

| Key | Value | Why |
| --- | --- | --- |
| `hold:{matchId}:{seatIndex}` | bookingId, TTL 10 min | the hold itself; Redis deletes it at expiry, so no sweeper is needed for seats |
| `holds:{matchId}` (ZSET) | member seatIndex, score = expiry ms | list live holds fast for seat-status (`ZRANGEBYSCORE now +inf`) |

**Flow:**
1. **Lua script** (runs atomically; Redis is single-threaded): if any `hold:` key exists → return 0 (nothing held). Else `SET` every key with a TTL + `ZADD`. All-or-nothing in one round trip, in microseconds, with no DB locks.
2. **Postgres check:** the seats aren't BOOKED/BLOCKED (a plain read, no lock). If one is → release the Redis keys → 409.
3. Insert the booking row (`expires_at`). If the DB transaction rolls back after step 1 → an `afterCompletion` hook releases the Redis keys (Redis isn't in the DB transaction, so this is a **compensating action**).
4. **Confirm** (after payment): Postgres `UPDATE … SET BOOKED WHERE id IN (…) AND status = 'AVAILABLE'` (D-006). Postgres has the final say.

**Interview:** why Lua and not MULTI/EXEC (MULTI can't do "check, then decide"); why `{matchId}` in braces (a hash tag: all keys of one match live on the same Redis Cluster node, which Lua requires); why Postgres still guards the confirm.

### What if Redis goes down?

**Three cases:**

| Case | What happens | Safe? |
| --- | --- | --- |
| **Redis restarts / fails over** (AOF everysec + replica) | Up to ~1 s of the latest holds is lost (D-006 RPO). Those seats look free; someone else may hold them. | ✅ Postgres decides at confirm: the first to confirm gets BOOKED; the other's conditional update hits 0 rows → FAILED → automatic refund. Rare, and fair enough. |
| **Redis unreachable for a while** | Holds can't be taken. | Depends on the policy (below). |
| **Redis loses everything** (no persistence) | Every live hold vanishes. | ✅ Still no double booking (same confirm guard), but many users get "paid → refunded". That's why AOF is on. |

**Policy when Redis is unreachable:**

| Option | How | Trade-off |
| --- | --- | --- |
| **A. Fail closed (503)**, D-014 | A circuit breaker (Phase 10) sees Redis is down → checkout returns 503 "try again" fast. Browsing still works (cached / Postgres). | Simple and consistent. Checkout is down for the failover time (seconds with a Sentinel/replica). |
| **B. Fall back to Postgres holds** | The circuit breaker switches to `ConditionalUpdateHoldStrategy` (already built!) until Redis is back. | Checkout stays up, but holds now live in **two** places. A Redis hold and a Postgres hold could cover the same seat during the switch → caught at confirm (one refund). After recovery, the Redis path must also respect Postgres HELD rows → more code, more edge cases. |
| C. Queue checkouts | Accept the request, hold later. | Bad UX for a seat map (the user wants an answer now). |

**Interview:** "What happens if your cache/lock store dies?" → name the failure modes (data loss window vs unavailability), say which property you keep (consistency: no double booking, guarded by the DB), and pick fail-closed or degrade with the cost spelled out. Redis HA: replica + Sentinel (automatic failover) or Redis Cluster.

### Lua script (atomic check-and-set over several keys)

**What:** code that runs inside Redis. Nothing else runs in between, so "are all free? then take all" has no gap.
**Where:** `resources/redis/*.lua`, called from `RedisSeatHolds`.
**Interview:** why not `SET NX` per seat? A failure on seat 3 leaves seats 1–2 held and needs a cleanup. Keep scripts short: they block every other client. In a cluster, all keys must share a hash tag.

### Compensating action (no shared transaction)

**What:** Redis can't roll back with Postgres, so a failure is undone by an explicit opposite action.
**Where:** `RedisHoldStrategy` (release on rollback), `TxCallbacks`.
**Interview:** register the undo *before* the call, because a timed-out call may still have run. What if the undo fails too? The TTL is the backstop. The same idea across services = the Saga pattern (Phase 8).

### Order of operations across two stores

**What:** with no shared transaction, the order decides what others can see in between.
**Where:** confirm commits BOOKED, *then* drops the hold; checkout takes the hold, *then* reads Postgres; seat-status reads Redis, *then* Postgres.
**Interview:** reverse any of these and a sold seat can look free for a moment.

### Cache-aside

**What:** read the cache; on a miss, read the DB and fill the cache. Writes change the DB and evict.
**Where:** `MatchService.prices` (`@Cacheable`, 10 s), evicted in `MatchAdminService` (`@CacheEvict`).
**Interview:** why evict instead of update? Two concurrent writers can leave the older value in the cache. Evict after the commit, or a reader re-caches the old value. A small race remains (a slow reader fills in an old value after the evict); the TTL bounds it. Others: write-through (cache and DB together), write-behind (DB later, can lose data).

### Micro-cache, cache stampede, request coalescing

**What:** cache for ~1 s. When an entry expires, one request reloads it and the rest wait, instead of all hitting the DB (a stampede).
**Where:** `SeatStatusCache` (Caffeine `get(key, loader)`).
**Interview:** other fixes: TTL jitter, refresh ahead, a lock. Why in-process and not Redis? The hot key's bandwidth: 25 KB × 5K reads/s. Cost: each instance has its own copy, so they can differ for up to 1 s. Prices have no coalescing: the query is small.

### Where seat status lives (patch vs evict)

**What:** three places: Postgres (BOOKED/BLOCKED), Redis (live holds only), and each app instance's memory (the merged 480-byte snapshot, for 1 s). The snapshot itself is never stored in Redis; Pub/Sub only carries the small change ("seat 42 → HELD").
**Where:** `SeatInventoryService.seatStatus` (merge), `SeatStatusCache` (memory + patch).
**Interview:** patching keeps the original 1 s expiry, so a lost message is wrong for at most ~1 s. If every patch restarted the timer, a busy match would never reload and errors would stay.

### Booking row before the Redis hold

**What:** checkout inserts the booking (uncommitted), then takes the Redis hold, then commits. If the hold fails, the insert rolls back.
**Where:** `BookingWriter.create`.
**Interview:** why this order? The Postgres strategies write `booking_id` on the seat, and the FK needs that row to exist; one order serves all strategies. Cost: each losing buyer pays for an INSERT + rollback. Redis first would reject losers before the INSERT. Measure in Phase 14 before changing it.

### HTTP cache headers

**What:** `Cache-Control` tells browsers and CDNs what they may reuse, and for how long.
**Where:** layout 1 year + `immutable` (versioned URL), match list/detail 60 s, prices 10 s, seat-status 1 s.
**Interview:** you can't evict a browser's cache, so change the URL (`?v=2`) or keep the time short. `public` vs `private`; `no-cache` (revalidate) vs `no-store`.

### Redis Pub/Sub

**What:** fire-and-forget broadcast to whoever is subscribed right now. No storage, no replay.
**Where:** channel `seat-changes`: `SeatChangePublisher` → `SeatChangeSubscriber`, on every instance.
**Interview:** vs Streams/Kafka: those store messages, with acks and replay. OK here because a lost message is corrected by the next 1 s reload. A subscribed connection can't run other commands.

### Sorted set (ZSET)

**What:** unique members sorted by a score; O(log N) updates, ranges by rank or score.
**Where:** `leaderboard:seats-sold` (`ZINCRBY`, `ZREVRANGE` → `GET /matches/top`); `holds:{matchId}` (score = expiry, range by score = live holds).
**Interview:** vs `GROUP BY … ORDER BY` on each read. A derived counter can drift (a crash between the commit and the increment), so the DB stays the truth.

### Distributed lock

**What:** `SET key token NX PX ttl`; unlock with Lua, only if the token is still yours.
**Where:** `RedisLock`, used by `BookingExpiryJob`.
**Interview:** why the token? After your TTL runs out, a plain `DEL` removes the next holder's lock. The TTL can also run out while you're still working (a GC pause), so the lock is for *efficiency*; *correctness* here comes from `SKIP LOCKED`. For correctness with a lock alone: fencing tokens. Redisson renews the TTL for you.

### Persistence and eviction

**What:** RDB = periodic snapshots; AOF = a log of writes. `maxmemory-policy` = what to do when memory is full.
**Where:** `compose.yaml`: AOF `everysec`, `noeviction`.
**Interview:** `allkeys-lru` suits a pure cache but would silently delete live holds. Cache and holds share one Redis here; in production, use two, each with its own policy.

### Fail fast on a dead dependency

**What:** short timeouts and rejecting immediately, so waiting requests don't use up threads and DB connections.
**Where:** `RedisClientConfig`, `spring.data.redis.timeout`.
**Interview:** the default queues commands for the whole timeout, so one dead dependency can take down everything. A Redis that is connected but hanging still costs 1 s per call → circuit breaker (Phase 10).

## Status

Phase 4 built (77 tests pass). PLAN.md items the user may tick: all 8 Phase 4 items. The active ⏸ marker is in `phase-5-frontend.md`.
