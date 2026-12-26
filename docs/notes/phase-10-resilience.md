# Phase 10: Resilience (plan + build log + concepts)

## Proposed plan (approved 2026-12-25)

**Already there:** timeouts on every HTTP and Redis call (10 s at the API gateway > 6 s in main > 4 s in payment), a fast 503 when Redis is disconnected, the outbox and retry queues, and nginx serving old copies of public pages.

**What's missing:** a dependency that is *slow* rather than down. If Redis hangs, each checkout holds a thread and a DB connection for 1 s. If the payment company hangs, requests pile up. Requests in progress when an instance dies also fail (17 in the Phase 7 test).

### What I'll build

| # | Where | Change |
| --- | --- | --- |
| 1 | main → Redis | **One circuit breaker** around holds, waiting room and top sellers. While it's open, checkout gives an immediate 503 (D-022) and browsing continues without the Redis data. |
| 2 | main → payment-service | **Circuit breaker + bulkhead** (max 20 calls at once), so slow payments can't use up the threads browsing needs. It retries only if the connection was never made. |
| 3 | payment → payment company | **Circuit breaker + one retry** with backoff and jitter, on timeouts and 5xx only. Shorter timeouts per try keep the total within 4 s. This is safe because the same payment id returns the same order. |
| 4 | API gateway | **Retry GETs once** on connection errors, for the Phase 7 failures. Never POSTs. |
| 5 | Degradation | Check each page with each dependency down, and fix what breaks. Redis being down no longer marks main-service unhealthy, since browsing still works. |
| 6 | Demo and tests | The fake gateway gets "slow" and "failing" modes, and `docker pause` makes Redis hang. A `resilience-demo.mjs` script compares response times with the breakers on and off. |

### Decisions to approve

- **D-048: Resilience4j core, called in code.** Its Spring starter and annotations hide the order of retry, breaker and bulkhead, and don't work on calls within the same class. Spring's built-in retry has no circuit breaker.
- **D-049: Retry only what is safe to repeat, and in one layer per failure.** If three layers each try 3 times, one click becomes 27 calls to a service that's already struggling.
- **D-050: Semaphore bulkhead, not a separate thread pool.** It's simpler and keeps the login and transaction context on the same thread. The HTTP timeout already limits how long a call can take.

**Not included:** dashboards for breaker state (I'll only log changes), Redis failover, and Kubernetes probes.

**Order:** 3 → 2 → 1 → 4 → 5 → 6, with tests at each step, then the notes, decisions and both `CONTEXT.md` files.

## Build log ✅ (2026-12-25)

### What was built

| Step | Where | Details |
| --- | --- | --- |
| 3 | `GatewayCalls` (payment-service) | Retry → breaker → HTTP. 2 tries of 1.8 s, 100–300 ms apart: 3.9 s at most. |
| 2 | `PaymentClient` (main-service) | Bulkhead → retry → breaker → HTTP. Retries only if it couldn't connect. A 503 from payment-service doesn't count as an outage: its own breaker handles that. |
| 1 | `RedisBreakerConfig` (main-service) | The breaker sits inside the Redis template and the cache writer, so no caller can forget it. When open, it looks like any Redis failure, so the old fallbacks still apply. |
| 4 | `RetryReadsFilter` (API gateway) | One more try for a GET whose connection broke. |
| 5 | `application.yaml` (main-service) | Redis is no longer part of the health check. |
| 6 | fake gateway, `scripts/resilience-demo.mjs` | `PUT /mode/slow`, `failing` or `normal`. |

**All breakers:** open when half of the calls in the last 10 s failed (at least 5 calls). After 5 s (Redis: 2 s), 3 trial calls decide. Each instance has its own.

**Different from the plan:** the gateway has its own small filter instead of Spring's Retry filter. Spring's also retries 5xx answers by default, and doesn't check whether half of the answer has already been sent.

### Measured (60 users, two main-service instances)

| Situation | Request | Breakers off: half / 95% within | Breakers on: half / 95% within |
| --- | --- | --- | --- |
| Payment company slow | Pay | 3.7 s / 4.1 s | 30 ms / 2.0 s |
| Payment company failing | Pay | 240 ms / 330 ms | 28 ms / 34 ms |
| Redis hangs | Checkout | 5.9 s / 7.8 s | 274 ms / 2.3 s |
| Redis hangs | My bookings (doesn't use Redis) | 2.6 s / 5.7 s | 266 ms / 1.3 s |

- "My bookings" shows the real danger: without the breaker, a hanging Redis also slows requests that don't need it, because checkouts hold the DB connections.
- About 250 ms of the Redis times is the API gateway waiting for its rate limiter before it lets the request pass.
- Back to normal 0–2 s after the repair.
- **One instance killed under load** (40 clients, 4,082 requests): 0 failed, 7 were retried. Phase 7: 17 failed.

### Each dependency stopped

| Stopped | Still works | Doesn't |
| --- | --- | --- |
| Redis | browsing, bookings, paying, staying logged in | checkout, new logins (503) |
| RabbitMQ | everything; events wait in the outbox | confirmations arrive later |
| payment-service | browsing, checkout | paying; the booking page works without payment details |
| payment company | everything else | paying |
| auth-service | browsing, and logged-in users until their token runs out | login, refresh |
| notification-service | everything | messages arrive later |
| main-service | the home and match pages, from cache | everything live |

### Problems found

| Problem | Cause | Fix |
| --- | --- | --- |
| About 32 seats blocked for 10 min after Redis hung | Redis ran the timed-out holds when it woke up, but the open breaker had refused the clean-up | the clean-up of a hold that was sent bypasses the breaker (`RedisSeatHolds.undoHold`) |
| The gateway didn't retry in a test | Java's HTTP client sends `Upgrade: h2c`, and the filter took any `Upgrade` for a WebSocket | check for `websocket` |
| `SeatUpdatesSocketTest` could hang forever | old race: it published before the server knew the viewer | wait for the first heartbeat, limit the wait |

**Known limit:** if a user gives up their seats while the breaker is open, the seats come free only when the hold ends (10 min at most). The same as with Redis down.

## Concepts

### Slow is worse than down

**What:** a dead dependency fails at once. A slow one keeps threads and connections busy until nothing is left for anyone else (cascading failure).
**Where:** the "My bookings" row above.
**Interview:** how does one slow service take down a whole site? Name the resource that runs out: threads, DB connections, memory.

### Timeout budget

**What:** each caller waits longer than everything it calls, retries included.
**Where:** API gateway 10 s > main-service 6 s > payment-service 3.9 s for two tries.
**Interview:** if the caller gives up first, the work goes on for nobody, and the user gets a vague error. Adding a retry means shorter timeouts per try.

### Retry with backoff and jitter

**What:** try again after a pause that grows, with a random part.
**Where:** `GatewayCalls`, `PaymentClient`, `RetryReadsFilter`.
**Interview:** only for calls that are safe to repeat, and only for errors that can pass (not 4xx). Jitter stops everybody from retrying at the same moment.

### Retry amplification

**What:** 3 layers with 3 tries each = 27 calls for one click.
**Where:** each failure is retried in one layer only (D-049).
**Interview:** retries help with a short glitch and make an overload worse. Other cures: a retry budget (e.g. at most 10% extra calls), or a breaker.

### Circuit breaker

**What:** closed (calls pass) → open (fail at once) → half-open (a few trial calls decide).
**Like:** the fuse box at home. It cuts the power when something is wrong, so one broken device doesn't burn the house down. Unlike a fuse, it tests by itself whether it can switch back on.
**Example:** Redis hangs → 5 checkouts wait 1 s each and fail → open: the next ones get a 503 without asking Redis → after 2 s, 3 trial calls → they work: closed; most fail: open for another 2 s.
**vs timeout and retry:** a timeout limits one call, a retry repairs a short glitch, a breaker remembers earlier calls and stops asking.
**Where:** `CircuitBreakers`, `GatewayCalls`.
**Interview:** it protects the caller's threads and gives the other side time to recover. What counts as a failure? Not 4xx. Time window or count? With little traffic, a count remembers failures from hours ago. Shared between instances? Usually not: that would need a network call itself.

### Order of the patterns

**What:** bulkhead → retry → breaker → HTTP, from the outside in.
**Where:** `PaymentClient`.
**Interview:** retry outside the breaker: every try counts, and an open breaker ends the retrying. The other way round, the breaker sees only the final result.

### Bulkhead

**What:** a limit on calls at once to one dependency, like the watertight compartments of a ship.
**Where:** `PaymentClient`, 20 calls.
**Interview:** semaphore (same thread, simple) or thread pool (the caller can stop waiting, but login and transaction context get lost). It helps from the first second; a breaker needs some failures first.

### A timeout doesn't mean "it didn't happen"

**What:** after a timeout, the other side may still do the work, even minutes later.
**Where:** `RedisHoldStrategy`: a hold that was sent is always taken back; one the breaker refused was never sent.
**Interview:** the reason for idempotency keys, compensating actions and TTLs.

### Graceful degradation and fallbacks

**What:** lose one feature, not the site.
**Where:** the table above. No top sellers → an empty list; no Redis cache → Postgres; main-service down → nginx serves old pages.
**Interview:** a fallback must be cheap and safe. Checkout has none on purpose: refusing is better than selling a seat twice (D-022).

### Health checks and dependencies

**What:** a health check should fail only if restarting or removing THIS instance helps.
**Where:** Redis and RabbitMQ are excluded in main-service.
**Interview:** if a shared dependency is part of the check, one outage removes every instance at once. Liveness and readiness: Kubernetes phase.

**Review:** still open. PLAN.md items the user may tick: all 4 Phase 10 items. Work goes on in [phase 11](phase-11-database-scaling.md).
