# Phase 0: Foundations (revision notes)

## 1. Functional requirements

**What:** what the system *does*, i.e. its features. They say nothing about how it's built.
**Why first:** every later choice (schema, services, locking) traces back to one of them. A fuzzy requirement leads to a wrong design.
**Format:** "Actor can do X", one line each. The final list is in [../requirements.md](../requirements.md).

---

## 2. Scope questions and answers

### a. Seat limit and blocking bots → D-001, D-002

A seat limit alone fails, because a bot just opens 100 accounts. Real systems stack several defenses:

| Layer | Technique | Stops |
| --- | --- | --- |
| Per booking | Max 6 seats | One request grabbing a whole stand |
| Per user, per match | Max 6 seats across all bookings | Repeating 6-seat bookings |
| Identity | Verified phone, one account per phone | Mass fake accounts |
| Rate limiting (Phase 9) | Limits per user, IP and device fingerprint | Scripts flooding requests |
| Challenge | CAPTCHA only when traffic looks suspicious | Simple bots |
| Waiting room (Phase 9) | Random or fair admission order | Bots winning by being milliseconds faster |
| Behaviour | Flag inhuman speed, headless browsers | Smarter bots |

**Chosen:** 6 per booking + 6 per user per match + phone OTP. Rate limiting and the waiting room come later.

### b. Cancellation and refunds → D-003

In the schema now, built later. Policy is **time-based** and stored **as data** (a `refund_policy` table, per match):

| Cancelled before the match | Refund |
| --- | --- |
| More than 7 days | 90% |
| 2–7 days | 50% |
| Under 48 hours | 0% |

**Why data, not code:** an admin can change the policy for each match without a redeploy.

### c. Flash sale access: FCFS vs waiting room → D-005

Scenario: 50,000 seats, 500,000 users, sale opens at 12:00:00.

**Option A: everyone at once (first come, first served)**

- Traffic goes from almost nothing to hundreds of thousands of requests per second in about a second. The DB, cache and payment service all take the spike together.
- Most requests fail anyway (only 50k seats), so you spend huge capacity just saying "sorry".
- Unfair: the fastest connections and bots win. Users see errors, refresh, and add more load.
- Simple to build, but only survives if you over-provision.

**Option B: virtual waiting room**

```text
users → waiting room (Redis queue) → admitted in batches (e.g. 2,000/min) → booking API
          "You are #48,213, about 6 min"
```

- The backend sees a **steady, controlled rate**: you design for 2k a minute, not 500k a second.
- Admitted users get a short-lived **access token**. The booking API rejects requests without one.
- Fair: order by arrival, or shuffle everyone who arrived before the start time (removes the bots' speed edge).
- Costs more to build (queue, tokens, position updates), and users wait.

**Key concept: load levelling.** You can't make the backend infinitely fast, so you control how much traffic reaches it. The same idea comes back with message queues in Phase 8.

**Chosen:** build FCFS (Phase 3), watch it break in a load test (Phase 14), add the waiting room (Phase 9).

### d. Hold on select vs hold at checkout → D-004

**Hold on select:** browsing users lock seats from real buyers, and every click is a write to the server.
**Hold at checkout:** a seat can be taken between selecting it and paying. That's annoying, but cheaper and fairer. Most real sites do this.

**Chosen:** hold at checkout.

**Question: if A checks out while B is still selecting the same seat, how is B blocked?**

There are two separate layers:

**Layer 1: the server enforces it (correctness).** One atomic operation:

```text
"Hold seat 42 for user A only if it's currently AVAILABLE"
```

- A wins and the seat becomes `HELD` (10 min TTL). B's checkout sees `HELD` and is rejected with **409 Conflict**.
- Even if both click in the same millisecond, only one wins. Making this atomic is Phase 3 (DB locks or Redis `SET NX`).

**Layer 2: the UI shows it (user experience).**

- After A's hold, the server **broadcasts** "seat 42 → HELD" over WebSocket or SSE (Phase 6).
- B's stadium greys out seat 42 live and removes it from B's selection.
- When a hold expires or payment fails, the server broadcasts "seat 42 → AVAILABLE".

```text
A: select ─────► checkout ──► [server: AVAILABLE→HELD ✅] ──broadcast──┐
B: select ─────────────── (still browsing) ◄── seat 42 turns grey ─────┘
B: checkout with 42 ──► [server: HELD ✗] → 409 "seat taken" (safety net)
```

**Rule:** *the UI is a hint, the server is the law.* Never rely on the frontend for correctness. Messages can be late, and users can call the API directly.

---

## 3. Non-functional requirements (NFRs) (in progress)

**What:** *how well* the system must work. Functional requirements decide **what** to build; NFRs decide **how**. The same feature for 100 users and for 500k users needs a different architecture.

| Category | The question it answers |
| --- | --- |
| Scale | How many users, requests per second, how much data? |
| Latency | How fast must each response be? |
| Availability | How much downtime is acceptable? (99.9% ≈ 8.7 h/year) |
| Consistency | Must every user see the same data instantly, or can it lag? |
| Durability | Can we ever lose data? |
| Security | Auth, payments (PCI), privacy |

### Exercise: is a few seconds of staleness OK?

| Feature | Stale OK? | Why |
| --- | --- | --- |
| Match list | ✅ Yes | Worst case: a badge is a few seconds late. Cache it hard. |
| Seat status in the stadium | ✅ Yes | It's a UI hint. WebSocket pushes keep the lag short. The hold step catches mistakes. |
| Hold / book a seat | ❌ **No** | It decides who owns the seat. A stale "AVAILABLE" lets two users both hold it, so they both pay → **double booking**. |

**Trap:** the hold check must read the **latest committed value** (the primary DB, or the single Redis key). If it reads a **read replica** that is 1 s behind, both users see AVAILABLE and both win. That comes back in Phase 11.

---

## 4. Consistency models

| Model | Meaning | Cost | Use it for |
| --- | --- | --- | --- |
| **Strong** | Every read sees the latest write, as if there were one copy of the data. | Slower: writes wait for coordination (locks, a single leader, quorum). Can refuse requests during a failure. | Seat hold, booking, payment state, the per-user seat count |
| **Eventual** | Copies converge if writes stop. A read may return old data for a short time. | Fast, scales out (caches, replicas, CDN), stays up during failures. | Match list, seat map view, search, analytics |

**Why not strong everywhere?** Every read would hit the one source of truth, so no caches or replicas. 500k users refreshing the match list would melt the primary DB.
**Why not eventual everywhere?** Double booking.

**Rule for this project:** *strong where money or ownership changes hands, eventual everywhere else.*

**Check: the 6 seats per user limit → strong.** Stale reads let a user go over 6. Fresh reads alone aren't enough: two tabs can read `count = 3` at the same moment and both book 3. The check and the increment must be **one atomic step** (a row lock, or Redis `INCRBY` + check). Phase 3.

---

## 5. CAP theorem

Data is copied across nodes. When the **network between them breaks (a partition)**, you must pick:

| Choice | Behaviour during a partition | Our features |
| --- | --- | --- |
| **CP** | Refuse or return an error rather than risk a wrong answer | Seat hold, booking, seat limit (an error beats a double booking) |
| **AP** | Answer from the local copy, which may be stale | Match list, seat map (stale data beats a blank page) |

- Partitions are a fact of life, so P is mandatory. The real choice is **C vs A, during a partition**.
- **PACELC:** with **no** partition, the trade-off is **latency vs consistency**. That's why we cache reads but send holds to the primary.

**Check: the payment times out and we don't know the outcome → show "pending" (CP).** Don't guess. "Don't know" is a state of its own (`PENDING_PAYMENT`).

- The seat stays **HELD** until the payment is resolved, so it can't be sold to someone else.
- Resolve it with the gateway's **webhook**, plus a **reconciliation job** that asks the gateway if the webhook never arrives (Phase 8).
- Retries carry an **idempotency key**, so the user is never charged twice (Phase 8).

---

## 6. Drafting the NFRs

### Scale: target 100K concurrent users

Each ~10× step breaks something new, so 1M is **not** "100K but more":

| Users | Breaks first | Fix |
| --- | --- | --- |
| 1 → 1K | Nothing | One server + one DB |
| 1K → 10K | DB reads, slow queries | Indexes, caching, a connection pool |
| 10K → 100K | One app server, write contention on hot seats | More app instances, Redis holds, queues, a waiting room |
| 100K → 1M+ | One DB primary, one region | Sharding, multi-region, CDN (Phase 11, conceptual) |

**Seats per match:** real stadium capacities (Narendra Modi ~132K, MCG ~100K, Eden Gardens ~68K, Lord's ~31K). Capacity is a total only, so we generate the stand, block and row layout ourselves (Phase 2).

### Latency: always p99, one target per endpoint

**p99** = 99% of requests are faster than this. Averages hide the slow tail.

| Endpoint | Normal | Flash sale |
| --- | --- | --- |
| Match list (cached) | < 100 ms | < 200 ms |
| Seat map | < 200 ms | < 500 ms |
| Seat hold | < 200 ms | < 1 s |

Time in the waiting room is **not** counted: the user isn't inside the system yet.

### Availability

| Target | Downtime a year |
| --- | --- |
| 99% | 3.65 days |
| 99.9% | 8.7 h |
| 99.99% | 52 min |
| 99.999% | 5 min |

- Each extra nine costs about 10× more (redundancy, failover, multiple zones).
- What matters most is **availability during the sale window**: 5 minutes down on a quiet day is fine, 5 minutes down during the sale is a disaster.
- CP for booking means errors during a partition. Redundancy keeps partitions and crashes rare and short.
- **SLO** = internal target. **SLA** = a promise to customers, with penalties.

### Durability

| Layer | Protects against |
| --- | --- |
| WAL + fsync | A process or power crash |
| Replication | Disk or machine failure |
| Backups + point-in-time recovery | Bad deploys, accidental `DELETE` |

- **RPO** = how much data you can lose. **RTO** = how long recovery can take.
- Redis can lose recent writes on a crash. That's fine for holds (temporary, 10-minute TTL), never for bookings. **Redis for temporary state, Postgres for the record.**

### The user's targets

- **Availability:** booking path 99.99% (≤ 4.3 min/month), browsing 99.9%.
- **Consistency:** strong for hold, booking, seat limit and payment. Eventual where stale reads are tolerable.
- **Durability:** confirmed bookings RPO = 0. Seat holds: see below.

**Availabilities multiply along a chain:** API × Redis × Postgres × gateway (99.95%) ≈ **99.92%**. A chain can't beat its weakest link. The fix is to make the weak link asynchronous (the `PENDING_PAYMENT` state), so booking keeps working while the gateway is down.

### RPO for seat holds

- Hold lost while the user is still entering payment details → they lose the seat. Annoying, acceptable.
- Hold lost **after** the user paid → B could hold and pay too. Prevented by an **atomic conditional update in Postgres** at confirmation (`WHERE status <> 'BOOKED'`). 0 rows updated → automatic refund.

| Redis persistence | Lost on a crash |
| --- | --- |
| None | Everything |
| RDB snapshot | Minutes |
| **AOF everysec** ✅ | About 1 s |
| AOF always | Nothing, but too slow |

**Proposed:** RPO for holds ≈ 1 s (AOF everysec + a replica). **A fast layer can be lossy if a durable layer has the final say.**

**Agreed:** hold RPO ≈ 1 s → D-006. Availability **99.9% everywhere first**, booking moves to 99.99% later → D-007. Final NFR table: [requirements.md](../requirements.md) N1–N5.

---

## 7. Capacity estimation

**Why:** turn the NFRs into numbers (requests per second, GB, MB/s) that drive design choices. Within 10× is good enough.

| Fact | Value |
| --- | --- |
| Seconds in a day | 86,400 ≈ 10⁵ |
| One Postgres primary (simple writes) | ~5K–10K/s |
| One Redis node | ~100K ops/s |
| One Spring Boot instance (simple JSON) | ~1K–5K req/s |
| 1 KB × 1M | 1 GB |

**Method:** requests/s = users × actions ÷ window → peak factor → storage = rows × bytes → bandwidth = requests/s × response size.

### Exercise: sale open (100K users, first 60 s, 100K seats)

| # | Question | Answer |
| --- | --- | --- |
| 1 | Seat map requests/s | 100K × 3 ÷ 60 = **5K/s average, ~10K peak** → 2–10 instances. Run at 50–70% utilization + 1 spare. |
| 2 | Holds/s | 100K × 1.5 ÷ 60 = **2.5K/s average, 5–10K peak**. Redis ✅ (~100K ops/s). Postgres **borderline**: up to 6 seats + the limit check per transaction, and row locks on hot seats make requests queue one at a time. → D-006 |
| 3 | Seat map size and bandwidth | 100K × 30 B = **3 MB**. 5K/s × 3 MB = **15 GB/s ≈ 120 Gbps** 🚨 = 12+ network cards, about $80/min egress, slow on 4G. |

**Fix: split static data from dynamic data.**

| Part | Changes? | Size | Served from |
| --- | --- | --- | --- |
| Layout (ids, positions, stand, price category) | Almost never | ~3 MB, ~300 KB per stand, gzip | CDN, cached for days |
| Status (2 bits per seat, fixed order) | Constantly | 25 KB | API, micro-cached about 1 s |
| Updates ("seat 42 → HELD") | Every hold | Bytes | WebSocket (Phase 6) |

Status bandwidth: 5K × 25 KB ≈ 125 MB/s ≈ 1 Gbps (**about 120× less**).

### Micro-caching: why a 1 s cache helps

The main gain is **backend load, not the speed of each read**: 5,000 req/s → 1 backend read per second, with the rest served from memory. That's about 5,000× less work, for ≤ 1 s of staleness (OK, the seat map is eventual).

| Term | Meaning |
| --- | --- |
| Micro-caching | A very short TTL on data that changes fast and is read heavily |
| Thundering herd / stampede | At expiry, many requests miss together and overload the source |
| Request coalescing | One request rebuilds the entry; the others reuse its result (like sharing one in-flight `Promise`) |

**Agreed:** layout/status split → D-008.

### Storage estimate

Formula: rows × bytes × growth. First separate what's **stored once** (stadium seats) from what **grows each match** (seat status per match, bookings).

Assumptions: 20 stadiums × 60K seats · 200 matches a year · 90% sold · 3 seats per booking · rows: stadium seat 100 B, match seat 50 B, booking 300 B.

| Table | One row = | Created |
| --- | --- | --- |
| `stadium_seat` | One physical chair | Once per stadium |
| `match_seat` | That chair for one match (status, price) | For every match |
| `booking` | One purchase | When a user buys |
| Redis hold | A temporary lock on a seat | Checkout; gone after 10 min |

| Item | Calculation | Result |
| --- | --- | --- |
| Stadium seats | 20 × 60K × 100 B | **120 MB**, never grows |
| Match seats | 200 × 60K × 50 B | **600 MB/year** |
| Bookings | 60K × 0.9 ÷ 3 = 18K per match × 200 × 300 B | **~1.08 GB/year** |
| 5-year total | 0.12 + 3 + 5.4 | **~8.5 GB** → no sharding (one Postgres holds TBs) |
| Redis holds | 50K concurrent × 100 B (peak, not a total) | **~5 MB** |

**Conclusion: small data, bursty traffic.** The bottleneck is throughput on hot seats, not storage, so the course focuses on locking, Redis, queues and the waiting room. Compare YouTube, where storage *is* the problem. **Estimates tell you which problem you have.**

**Check: no split (150 B `match_seat`)** → 1.8 GB a year, 9 GB over 5 years, ~14.4 GB in total. Still fine. So **storage isn't the reason to split:**

| Reason | Why |
| --- | --- |
| One source of truth | Fix a layout in 1 row, not one per match. No match can disagree with another. |
| Small rows on the hot table | 50 B → ~3× more rows per 8 KB page → more of `match_seat` stays in Postgres's memory cache during the sale |
| Static vs dynamic (D-008) | The schema mirrors the CDN layout vs live status split |

**Lesson:** when storage is cheap, decide by correctness and hot-path performance.

## High-level architecture (v1)

```
Browser (Next.js) ──► CDN: layout JSON, JS, images (cached for days, D-008)
      │ REST + WebSocket
      ▼
Load balancer ──► API instances ×N (Spring Boot, stateless, modular monolith, D-009)
                     │            ├──► Redis: holds + TTL · 1 s status cache · pub/sub
                     │            └──► Postgres: source of truth (match_seat, booking, payment)
                     └──◄ webhook ── Payment gateway (external, async)
```

| Box | Job | Why |
| --- | --- | --- |
| CDN | Static layout and assets | Takes away 99% of the bandwidth |
| Load balancer | Spreads requests | A single instance handles ~1–5K req/s; peak is ~10K/s |
| Stateless API | No in-memory sessions | Any instance can serve any request, so you scale by adding instances (like PM2 cluster mode) |
| Redis | Holds, micro-cache, pub/sub | Fast enough for 5–10K holds/s (D-006) |
| Postgres | Final say | Its conditional update stops double-booking |
| Payment gateway | Takes the money | Asynchronous: it reports back through a webhook |

### Flows

1. **Browse:** layout from the CDN. Status from API → Redis 1 s cache → Postgres (about once a second).
2. **Hold:** `SET seat:{match}:{id} user NX EX 600` for each seat, all-or-nothing → publish the delta → every instance pushes it over WebSocket.
3. **Pay:** booking `PENDING_PAYMENT` (with `expires_at`) → gateway. **The webhook is the truth, not the browser redirect** (the user may close the tab). Then `UPDATE match_seat SET status='BOOKED' WHERE ... AND status='AVAILABLE'`. Wrong row count → refund.
4. **Expiry:** the TTL ends → the seat is free → an AVAILABLE delta is broadcast.

### Modular monolith first (D-009)

| Option | Pros | Cons |
| --- | --- | --- |
| **One app, clean modules** ✅ | One deploy and real DB transactions | Modules can't scale separately |
| Microservices from day 1 | Each service scales on its own | Distributed transactions and service discovery come before the basics |

### Edge case: a late webhook after the hold expired (D-010)

Case: user 1's hold expires at 10:00:00. User 2 holds the seat at 10:00:05. User 1's webhook arrives at 10:00:30.

- Without D-010: Postgres still says `AVAILABLE` (holds live only in Redis), so **user 1 wins** and user 2 pays and is then refunded. The webhook doesn't touch Redis or user 2.
- The guard **stops double-booking but not unfair outcomes.**

| Option | Winner | Problem |
| --- | --- | --- |
| First to pay wins | User 1 | Unfair to user 2, who played by the rules |
| Check the Redis hold at confirm time | User 2 | If Redis loses the hold, a valid payer gets refunded |
| **`expires_at` on the booking + gateway timeout shorter than the hold** ✅ | User 2 | Very rarely, a few-seconds-late payer is refunded (fair) |

**Rule:** money that arrives after a hold expires never takes a seat. It always gets refunded.

## Code structure: package by feature (D-011)

| | By feature ✅ | By layer |
| --- | --- | --- |
| Changing one feature | One folder | Edits across 4–5 folders |
| Phase 7 split (D-009) | Move `payment/` and it becomes a service | Pick files out of every layer |
| Hiding internals | **Package-private** classes, so other modules can't use `BookingRepository` | Everything must be `public` |
| Seeing coupling | A cross-module import stands out | Invisible |
| Small CRUD apps, tutorials | More folders | Simple and familiar |

TS analogy: by feature = NestJS modules; by layer = Express `controllers/`, `services/`, `models/`.
Java package ≈ TS module: no access modifier = visible only inside the package (not "exported").

### Shared code: `common/`

```
common/exception/  NotFoundException, ConflictException, GlobalExceptionHandler (@RestControllerAdvice)
common/config/     cross-cutting config
booking/SeatAlreadyHeldException extends ConflictException   ← domain exceptions stay in their feature
```

- One global handler gives one error JSON shape. No try/catch in controllers (like Express error middleware plus an `HttpError` base class).
- **Rule: features → common, never common → feature.** If something mentions seats or bookings, it doesn't go in `common`.
- Phase 7: `common` becomes a shared library or is copied into each service (coupling vs drift). Keep it tiny.
- The handler itself, `ProblemDetail` (RFC 9457), is covered in Phase 1.

## Core entities (first draft, as JPA classes)

| Module | Entities |
| --- | --- |
| seat | `Stadium` → `Stand` → `Block` → `Seat` (physical, stored once) · `MatchSeat` (status + price per match: the hot table) |
| match | `Match` · `Sale` (time window + discount) · `RefundPolicyTier` (D-003) |
| booking | `Booking` (`PENDING_PAYMENT` + `expires_at`, D-010) → `BookingSeat` (price snapshot) |
| payment | `Payment` (gateway order id, status, refund) |
| user | `User` (unique E.164 phone, D-002) |

### JPA rules learnt from the review

| Rule | Why |
| --- | --- |
| `@JoinColumn(name = "stand_id")`, never `"id"` | `"id"` maps the FK onto the PK column → `MappingException: Column 'id' is duplicated` |
| Always `@ManyToOne(fetch = LAZY)` | The default is EAGER, so every query also loads the parent → N+1 queries |
| Name the field after the object (`stadium`), not `stadiumId` | It holds an entity, not an id |
| Same module → `@ManyToOne`. Cross-module → plain `UUID` id | Modules stay decoupled for the Phase 7 split (D-011) |
| `@Size` only on String/collections. Ranges are DB `CHECK`s, and Bean Validation goes on DTOs | `@Size` on Integer fails. The DB is the final guard |
| Money = `BigDecimal` + `numeric(10,2)` | `double` can't store 0.1 exactly |
| Time = `Instant` → `timestamptz` | One UTC point in time; convert in the UI |
| `EnumType.STRING` | `ORDINAL` corrupts data if the enum is reordered |
| No stored counts (`seatsBooked`) or derived flags (`ON_SALE`) | They can drift from the truth |
| No `HELD` in Postgres | Holds live in Redis (D-006); Postgres stores only the final outcome |
| A `protected` no-arg constructor + state-change methods (`confirm()`) | JPA needs the no-arg constructor; the methods block illegal status transitions |
| Table `users`, not `user` | `user` is reserved in Postgres |

### Seat map: 2D, not 3D (D-012)

The user's call. The system design stays the same (holds, live status, rendering thousands of seats); 3D only added graphics work. Layout positions become x/y.

### Pricing: per block per match (D-013)

Each block belongs to exactly one tier, so a price per block also varies by tier.

| Option | Rows/match | Verdict |
| --- | --- | --- |
| Price on every `match_seat` | 60K | Too many to set; rewrites hot rows; bigger seat map payload |
| **`match_block_prices(match, block, price)`** ✅ | ~100 | One simple rule. The client fetches ~100 prices and maps seat → block |
| Tier price + block override | few | Two tables + "which one wins?" logic |

- `price` was removed from `match_seats`, so the hot rows are smaller.
- Final price = block price − sale discount, **snapshotted on `booking_seats`**, so later price changes never affect what was paid.
- "Set all LOWER blocks to ₹X" is a UI bulk action, not a schema feature.

## REST API (first draft)

All under `/api/v1`. This becomes the OpenAPI spec in Phase 1.

### Browse (public, cache-heavy: D-008, D-013)

| Method | Path | Purpose | Caching |
| --- | --- | --- | --- |
| GET | `/matches?from=&page=&size=` | Upcoming matches (F2) | CDN, ~1 min |
| GET | `/matches/{matchId}` | Match details, stadium, sales | CDN, ~1 min |
| GET | `/stadiums/{stadiumId}/layout?v={version}` | Static layout: stands, blocks, seats (x/y, `seat_index`) | CDN, days (versioned URL) |
| GET | `/matches/{matchId}/prices` | ~100 block prices + active sale discount | ~10 s |
| GET | `/matches/{matchId}/seat-status` | **Binary**, 2 bits per seat in `seat_index` order (~25 KB) | Micro-cached 1 s + coalescing |
| WS | `/ws/matches/{matchId}` | Seat deltas ("42 → HELD") | Phase 6 |

### Auth (D-002)

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/auth/otp/request` | Send an OTP to a phone (rate-limited per phone and IP, Phase 9) |
| POST | `/auth/otp/verify` | Verify the OTP → access + refresh tokens. Creates the user on first login |
| POST | `/auth/refresh` | New access token |
| GET | `/me` | Current user |

### Booking + payment (the 4 flows)

| Method | Path | Purpose | Key responses |
| --- | --- | --- | --- |
| POST | `/bookings` + `Idempotency-Key` header | **Checkout** = Redis holds for every seat (all-or-nothing) + a `PENDING_PAYMENT` booking with `expires_at` | 201 `{bookingId, expiresAt, total}` · 409 a seat is taken · 422 over 6 seats (R1) |
| GET | `/bookings/{id}` | Status, polled after the gateway redirect | 200 |
| POST | `/bookings/{id}/release` | User leaves checkout → holds are freed early (`PENDING_PAYMENT → EXPIRED`) | 204 |
| POST | `/bookings/{id}/payments` + `Idempotency-Key` | Create a gateway order → `{orderId, checkoutUrl}` | 201 · 410 Gone if the hold expired |
| POST | `/webhooks/payment` | Gateway → us. Verify the HMAC signature (no user auth). Idempotent. Confirm or refund (D-006, D-010) | 200 fast, even for duplicates |
| GET | `/me/bookings?page=` | Booking history (F10) | 200 |
| POST | `/bookings/{id}/cancel` | Cancel + refund using the policy tiers (F11, later) | 200 · 409 if not CONFIRMED |

**Why checkout is a single `POST /bookings` and not `POST /holds` then `POST /bookings`:** D-010 needs the booking row (with `expires_at`) to exist the moment the hold does. Two calls would leave a gap where a hold has no booking.

### Admin (role ADMIN)

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/admin/stadiums` | Create a stadium (A1) |
| PUT | `/admin/stadiums/{id}/layout` | Bulk import stands/blocks/seats. Assigns `seat_index` and bumps the layout version |
| POST | `/admin/matches` | Create a match (A2). Creates a `match_seats` row for each active seat |
| PUT | `/admin/matches/{id}/block-prices` | Bulk-set block prices (D-013). "All LOWER = ₹X" is a UI helper |
| POST | `/admin/matches/{id}/sales` | Create a flash sale (A3) |
| PUT | `/admin/matches/{id}/refund-policy` | Replace the refund tiers (A4) |
| PATCH | `/admin/matches/{id}/seats` | Block or unblock seats for this match |
| GET | `/admin/matches/{id}/stats` | Seats sold, revenue (A5) |

**Status codes used:** 409 conflict (seat taken, wrong state) · 410 gone (hold expired) · 422 business rule broken · 429 rate-limited.

## CAP theorem: consistency per operation (D-014)

During a **network partition** (P), each operation chooses **C** (latest data or an error) or **A** (always answer, maybe stale).

| Operation | Choice | If unreachable | If you picked the other one |
| --- | --- | --- | --- |
| Seat map, match list, layout, prices | A | Serve cached/stale data | C → the page errors during a blip, for data that's re-checked anyway |
| **Seat hold** | **C** | 503, retry | A → two nodes both accept a hold → both pay → one is refunded after paying (unfair, D-010) |
| **Booking confirm** | **C** | Error; the gateway retries the webhook | A → a double-booking risk |
| Status right after paying | C (read from the primary) | | A → a replica says "pending" for a paid booking |
| Booking history | A + **read-your-writes** | Stale is OK | Missing the booking you just made → panic, pays again |

- **Seeing ≠ deciding.** The user *sees* a seat as free (A). The backend *accepting* the hold must be C (one Redis primary decides).
- Hold = C with a **small, bounded A window**: Redis failover can lose about 1 s of holds (D-006). Safe because Postgres is the final C guard.
- **Rule:** decides ownership or moves money → C. Only displays → A, because the C side re-checks.
- **Read-your-writes:** right after a write, read that user's data from the primary (or from the write's response). Matters in Phase 11 when replicas lag.
- **PACELC:** even without a partition, it's latency vs consistency. The 1 s micro-cache picks latency.

