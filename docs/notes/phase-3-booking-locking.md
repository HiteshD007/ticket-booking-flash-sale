# Phase 3: Booking, Seat Holds & Locking (build log + concepts)

> Build-first mode. **Concepts** = study list for after the project and for interviews:
> what it is · where it's used here · interview angles.

## Build log

### Booking + holds + locking ✅ (2026-12-23)

- **`V2` migration:** `match_seats` gets HELD + `version`; `bookings` gets `idempotency_key` + `request_hash` (unique per user); sales get `scope` + `sale_blocks` / `sale_seats`, and `sales_no_overlap` is dropped (D-020).
- **Checkout = one transaction:** advisory lock (user, match) → idempotency lookup → bookable? (D-021) → limits (R1) → insert booking → hold seats (strategy) → price + snapshot. Any failure rolls back everything.
- **4 hold strategies** (D-019): conditional UPDATE (default), pessimistic `FOR UPDATE`, optimistic `@Version`, naive (tests only).
- **Expiry:** a sweeper every 15 s with `FOR UPDATE SKIP LOCKED`; `confirm()` refuses an expired hold even if the sweeper hasn't run (D-010).
- **Dynamic sales:** `SalePricingService` is the one place prices are computed (display + checkout); best discount wins.
- **Module dependencies:** `booking → match, seat, user` · `match → seat`. Seat never calls up.

**Race test result** (50 buyers, 1 seat, at once):

| Strategy | Winners | 409s |
| --- | --- | --- |
| naive (check-then-act) | **10** ❌ | 40 |
| conditional / pessimistic / optimistic | 1 ✅ | 49 |

Only 10 naive "winners", not 50: the DB connection pool has 10 connections, so at most 10 checkouts run at once.

**Comparison** (60 users × 2 seats from 20 hot seats, 16 threads): all three had 9 successes, no seat held twice, and timings of 150–220 ms total. At this tiny scale they're about equal. The differences (connections held while waiting, retry storms) only show under real load (Phase 14) and are a reason to move holds to Redis (Phase 4).

### How to run the race demo yourself

| Way | Command | Shows |
| --- | --- | --- |
| JUnit (all 4 strategies, incl. naive) | `mvn -pl main-service test -Dtest=ConcurrencyTest` from `backend/` (Docker running), or ▶ next to the class in IntelliJ | naive ~10 winners; the others exactly 1 |
| Real HTTP against the running app | `./scripts/race-demo.sh 50 500` (Git Bash, from `backend/`) | 1 × 201, 49 × 409 |

- The script makes 50 users, then fires 50 `curl`s in the background (`&`) and `wait`s for all of them, so they hit the server together.
- HTTP uses the app's strategy (`booking.lock-strategy`). To try another one: set env `BOOKING_LOCK_STRATEGY=pessimistic` (or `optimistic`) and restart. Naive exists only in tests, so it can't ship.
- Real load-testing tools (k6, Gatling, JMeter) come in Phase 14.

## Concepts

### Idempotency key

**What:** a client-generated unique id sent with a non-idempotent request (POST), so the server does the work **once**, however many times the request arrives.
**Where:** `POST /bookings` (`Idempotency-Key` header). Later `POST /bookings/{id}/payments` (Phase 8). Stripe and Razorpay APIs work the same way.

**How the frontend creates it:**
- `crypto.randomUUID()` when the user **starts one checkout attempt** (clicks "Checkout"). Keep it in component state, or in `sessionStorage` so it survives a page reload.
- **Same key = the same attempt being retried:** a double click, a network timeout followed by a retry, a reload during checkout, the browser or a proxy resending. → The server returns the **same booking**.
- **New key = a new attempt:** the user changed seats, or the earlier booking expired or was released and they try again. → A new booking.
- Rule of thumb: a new key per **user intent**, not per HTTP request.

**How the server handles it:**

| Case | Result |
| --- | --- |
| New key | Do the work, store the key with the result (`UNIQUE (user_id, idempotency_key)`) |
| Same key, same body | Return the stored result (no second hold) |
| Same key, different body | 422: the client reused a key by mistake |
| Two identical requests at the same moment | Both try to insert. The unique constraint lets one win; the loser reads and returns the winner's booking |

- Scoped **per user**, so two users' keys can never collide.

**Interview angles:**
- Which HTTP methods are already idempotent? GET, PUT, DELETE. POST isn't, which is why it needs a key.
- Why not dedupe on the request body? A user may legitimately book the same seats again after a hold expired. The body can't tell "retry" from "new attempt"; the key can.
- What if a duplicate arrives while the first request is still running? Either the unique constraint plus waiting for the result, or 409 "in progress".
- Where should keys live, and for how long? Stored with the result (the booking row here), or in Redis with a TTL (e.g. 24 h) for generic APIs.
- Exactly-once vs at-least-once: networks give at-least-once delivery. Idempotency turns that into effectively-once processing.

### Race condition: check-then-act

**What:** two requests both *check* ("seat free?"), both see yes, both *act* (take it). The gap between the read and the write is the bug.
**Where:** `NaiveHoldStrategy` (tests) reproduces it: 10 buyers got the same seat.
**Interview:** "How do you prevent double booking?" → close the gap: lock the row (pessimistic), detect the conflict at write time (optimistic), or make check + write one atomic statement (conditional update). Also: why doesn't a Java `synchronized` work? Several app instances; the DB is the shared truth.

### Pessimistic locking (`SELECT … FOR UPDATE`)

**What:** lock the rows when you read them; others trying to lock them **wait** until you commit.
**Where:** `PessimisticHoldStrategy`, `MatchSeatRepository.lockForHold` (`@Lock(PESSIMISTIC_WRITE)`); `BookingRepository.findByIdForUpdate` (confirm/release).
**Interview:** good when conflicts are common and the transaction is short. Cost: waiting threads hold DB connections, so a long transaction blocks everyone. Variants: `NOWAIT` (fail immediately), `SKIP LOCKED` (skip), lock timeouts.

### Optimistic locking (`@Version`)

**What:** no lock when reading. Every UPDATE adds `WHERE version = ?` and bumps it. 0 rows updated → someone changed it first → `OptimisticLockException` → 409 / retry.
**Where:** `MatchSeatEntity.version`, `OptimisticHoldStrategy`. Native UPDATEs bump `version` by hand.
**Interview:** best when conflicts are **rare** (editing a profile, admin forms). Bad for hot rows (flash sale): most attempts fail and retry. The classic "lost update" fix. HTTP version: `ETag` + `If-Match`.

### Atomic conditional update (compare-and-set)

**What:** `UPDATE … SET status='HELD' WHERE status='AVAILABLE'`, then check how many rows changed. The check and the write are one statement, so there's no gap.
**Where:** default strategy `ConditionalUpdateHoldStrategy`, `MatchSeatRepository.holdIfAvailable`; confirm (`confirmByBooking`, D-006); admin seat blocking.
**Interview:** the same idea as CAS in CPUs and Redis `SET NX`. All-or-nothing for several rows: if the count is short, roll back the transaction.

### Deadlock and lock ordering

**What:** transaction A locks seat 1 and waits for seat 2; B locks seat 2 and waits for seat 1. Postgres detects it and kills one (error 40P01).
**Where:** every multi-seat lock happens in **id order** (`ORDER BY ms.id FOR UPDATE`, `hibernate.order_updates`). Leftovers map to 409 `CONCURRENT_UPDATE` (`GlobalExceptionHandler`).
**Interview:** fixes: a consistent lock order, short transactions, lock timeouts, retrying the victim.

### Isolation level: READ COMMITTED (Postgres default)

**What:** each statement sees data committed before *it* started. When an UPDATE waits on a locked row, Postgres re-checks the WHERE clause after the lock is released.
**Where:** why `holdIfAvailable` is safe: a seat taken meanwhile no longer matches `status = 'AVAILABLE'` and drops out.
**Interview:** know the 4 levels and their anomalies (dirty read, non-repeatable read, phantom, lost update, write skew). SERIALIZABLE avoids them all but throws serialization failures you must retry.

### Advisory lock

**What:** a lock on an arbitrary number (not a row) that you define. `pg_advisory_xact_lock(key)` is released at commit.
**Where:** `BookingRepository.lockUserMatch`: serializes one user's checkouts for one match, so two parallel requests can't both pass the "6 seats per user" COUNT check.
**Interview:** for invariants that span rows (counts, sums), where there's no single row to lock. Alternatives: a counter row with `FOR UPDATE`, SERIALIZABLE, a Redis lock.

### `FOR UPDATE SKIP LOCKED` (DB as a job queue)

**What:** lock the rows you can; skip the ones others hold, instead of waiting.
**Where:** `BookingRepository.lockExpiredIds` (sweeper): several app instances split expired bookings without double-processing them, and skip a booking that's being confirmed.
**Interview:** the standard "Postgres as a queue" pattern. Workers never block each other.

### Seat hold with TTL + expiry sweeper

**What:** a temporary reservation that ends on its own. The expiry time is stored (`bookings.expires_at`); a background job cleans up.
**Where:** `BookingExpiryJob` (`@Scheduled(fixedDelay)`), `BookingWriter.expireBatch`; `confirm()` re-checks `expires_at` (D-010).
**Interview:** never rely on the job alone; check expiry at use time too. `fixedDelay` (wait after the run ends, so runs never overlap) vs `fixedRate` (every N s regardless). Phase 4: Redis key TTL does this natively.

### Transaction propagation

**What:** what a `@Transactional` method does when a transaction already exists.

| Propagation | Behaviour | Used here |
| --- | --- | --- |
| REQUIRED (default) | join the existing one, or start one | most services |
| MANDATORY | must already be in one, else throw | `SeatHoldService` writes |
| REQUIRES_NEW | suspend the outer one, start a new one | (audit logs, outbox later) |
| NOT_SUPPORTED | run without one | `ConcurrencyTest`, `BookingFlowTest` |

**Interview:** "inner method throws in a joined transaction" → the whole transaction is marked rollback-only (`UnexpectedRollbackException` if the outer code tries to commit).

### Self-invocation trap (Spring proxies)

**What:** `@Transactional` works by wrapping the bean in a proxy. `this.method()` inside the same class bypasses the proxy → **no transaction**.
**Where:** why `BookingWriter` (transactional) is a separate bean from `BookingService` (which catches the idempotency race after the rollback).
**Interview:** fixes: a separate bean (used here), self-injection, `TransactionTemplate`. Same trap for `@Async` and `@Cacheable`. Also: private methods are never proxied.

### N+1 queries and `@BatchSize`

**What:** 1 query for N parents + N queries for their children. `@BatchSize(50)` loads the children of up to 50 parents in one `IN (…)` query.
**Where:** `BookingEntity.seats` (booking history page); `SeatHoldService.describe` describes all seats of a page in one query.
**Interview:** fixes: `JOIN FETCH` (careful with pagination: it pages in memory), `@EntityGraph`, batch size, DTO projections.

### `@ElementCollection`

**What:** a collection of plain values (not entities) stored in a child table, owned by the parent.
**Where:** `SaleEntity.blockIds` (`sale_blocks`), `seatIndexes` (`sale_seats`).
**Interview:** vs `@OneToMany` entities: no identity or lifecycle of its own. Updating it rewrites the rows.

### Strategy pattern

**What:** one interface, swappable implementations, chosen by config or at runtime.
**Where:** `SeatHoldStrategy` + 3 implementations (and naive in tests), picked by `booking.lock-strategy`; Spring injects all of them as a `List`.
**Interview:** open/closed principle. Adding the Phase 4 Redis hold is a new implementation, with no change to the booking code.

### `@ConfigurationProperties`

**What:** binds `booking.*` from YAML into a typed record, with defaults and startup validation.
**Where:** `BookingProperties`.
**Interview:** vs `@Value` (scattered strings, no type safety). Relaxed binding: `hold-duration` → `holdDuration`; `10m` → `Duration`.

### Connection pool as a concurrency limit

**What:** HikariCP has 10 connections by default; request 11 waits for a free one.
**Where:** why only 10 naive buyers "won": only 10 transactions ran at the same time.
**Interview:** pool size ≈ CPU cores × 2 for the DB, not "as big as possible". Long transactions or lock waits starve the pool. Phase 11 goes deeper.

### Testing concurrency and transactions

**What:** a test wrapped in one rolled-back transaction can't show a rollback or a parallel commit.
**Where:** `ConcurrencyTest` and `BookingFlowTest` run with `NOT_SUPPORTED` and clean up explicitly (`TestData`); a `CountDownLatch` starts all threads together.
**Interview:** how do you test race conditions? Many threads + a start gate + checking an invariant afterwards ("no seat in two bookings").

## Status

Phase 3 built (60 tests pass). PLAN.md items the user may tick: all 7 Phase 3 items. The active ⏸ marker is in `phase-4-redis.md`.
