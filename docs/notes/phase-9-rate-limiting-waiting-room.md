# Phase 9: Rate Limiting & Virtual Waiting Room (build log + concepts)

> Build-first mode. **Concepts** = study list for after the project and for interviews:
> what it is · where it's used here · interview angles.

## Build log

### Part 1: rate limiting ✅ (2026-12-24)

`RateLimitFilter` in the gateway, counters in Redis. Values are in the gateway's `application.yaml`:

| Limit | Counted per | At once | Then |
| --- | --- | --- | --- |
| login (ask for / enter a code) | IP | 30 | 1 per second |
| checkout and pay | user | 5 | 1 every 2 s |
| everything else, logged in | user | 40 | 20 per second |
| everything else, not logged in | IP | 200 | 50 per second |

- Too many → 429 `RATE_LIMITED` with `Retry-After`. The page shows the message.
- Payment webhooks aren't limited: refusing one only delays somebody's booking.
- **Spring's token bucket, but our own filter.** Spring's ready-made filter answers with an empty body and needs one route per limit.
- **The IP comes from the last entry of `X-Forwarded-For`.** nginx adds that one; a client can invent the others.
- Compose raises the limits **per IP** (dev only): Docker shows every visitor under one address. The limits per user are the real ones.

### Part 2: waiting room ✅ (2026-12-24)

- New module `waitingroom` in main-service. V6: a row in `waiting_rooms` = this match has one. The queue is in Redis.
- **Two Lua scripts:** `waiting-room.lua` (join, or ask for the place) and `admit-waiting.lua` (fill free places, once a second).
- **No lock for the admission job.** Every instance runs it; the script counts and admits in one step, so the cap holds (tested with 10 threads).
- A place ends after a successful checkout, after 5 minutes, or 90 s after the page was closed.
- Checkout without a place → 409 `NOT_ADMITTED`. Checked **before** the transaction, so a crowd can't use up the DB connections.
- A repeated checkout (same idempotency key) still returns its booking, although the place is already gone.

### Part 3: frontend ✅ (2026-12-24)

- `components/waiting-room.tsx` wraps the seat map: join → position → seat map with the time left.
- The page only guides people. The rule is enforced at checkout.
- The tab's title changes to "It's your turn!", because people wait in another tab.

### Part 4: demo ✅ (2026-12-24)

`scripts/crowd-demo.mjs`, 200 people who all want the same 300 seats:

| | Without | With, 20 places |
| --- | --- | --- |
| shopping at the same time | 200 | 20 |
| "someone just took your seat" | 72–97 | 11 |
| everybody done after | 7–9 s | 35–37 s |

**The trade-off:** far fewer failed checkouts, but the whole sale takes longer. Checkout itself wasn't faster with the room: 200 people don't overload this backend. The protection matters with far bigger crowds (load tests: Phase 14).

**Also checked** in Docker:

| Case | Result |
| --- | --- |
| a bot sends 100 checkouts at once | 5 handled, 95 × 429; another user at the same moment: 201 |
| Redis stopped | browsing works, checkout and queue answer 503 in about 30 ms, no rate limits |
| Redis back | the queue works again after 1 s, places kept |

**Left out on purpose:** CAPTCHA (needs an outside provider). One person with several phone numbers still gets several places.

## Plan (approved 2026-12-24, D-044 to D-047)

1. Rate limiting · 2. Waiting room backend · 3. Frontend · 4. Demo script. All built.

## Concepts

### Rate limiting algorithms

**What:** token bucket = a bucket fills at a steady rate and each request takes a token, so short bursts are fine.
**Where:** `RateLimitFilter`, `RateLimitProperties`, Spring's `RedisRateLimiter`.
**Interview:** fixed window lets double through at the edge. Sliding log is exact but stores every request. Sliding counter is an approximation. Leaky bucket = constant output, no bursts.

### Distributed rate limiting

**What:** all gateway instances share one count, or N instances allow N times the limit.
**Where:** keys `request_rate_limiter.{…}` in Redis; read and write in one Lua script, so there's no race.
**Interview:** cost = one Redis call per request. Alternative: count locally and sync now and then (faster, less exact).

### Fail open vs fail closed

**What:** what a check does when it can't decide.
**Where:** the rate limiter lets requests through; checkout and the waiting room refuse.
**Interview:** open when the check only protects capacity, closed when it protects correctness.

### Who is the client?

**What:** a user id is exact but needs a login. An IP can hide thousands of people (mobile networks), and `X-Forwarded-For` can be faked.
**Where:** `RateLimitFilter.ip()` trusts only the last hop.
**Interview:** trust exactly as many entries as you have proxies. Attackers with many IPs → limits per phone number too (auth-service has them).

### 429 and Retry-After

**What:** "too many requests, come back in N seconds".
**Where:** `RateLimitFilter.refuse`. nginx serves its old copy of a public page on 429.
**Interview:** clients should wait longer each time and add random jitter. 429 = you send too much; 503 = we can't cope.

### Virtual waiting room

**What:** load levelling for people: the crowd waits in a cheap queue, and only as many as the system can serve get in.
**Where:** module `waitingroom`, `components/waiting-room.tsx`.
**Interview:** vs autoscaling: too slow for a spike within seconds, and the seats are limited anyway. A cap on active users adapts to how fast people buy; a fixed number per minute doesn't.

### Fair ordering

**What:** early arrivals get a random place, later ones are served first come, first served.
**Where:** the ZSET score: random below 1 if early, arrival number from 1 on. So the early ones are always ahead.
**Interview:** pure first come, first served rewards bots and fast networks. The random number must be unguessable (`SecureRandom`), and joining again must not draw a new one.

### Lease and heartbeat

**What:** a place is only lent. Whoever stops asking loses it, so closed tabs don't block the queue.
**Where:** `active:{matchId}` (extended by every poll) and `deadline:{matchId}` (never extended).
**Interview:** two limits are needed: without the fixed one, an open tab keeps its place forever. The grace time is over a minute because browsers slow down background tabs.

### Polling vs push

**What:** the page asks for its place every 2–15 s; the server decides how often.
**Where:** `pollAfterMs`, `nextPollMs` (±20% jitter).
**Interview:** push needs an open connection per waiting person. Jitter prevents a thundering herd: everybody who joined at the same second asking at the same second.

### Enforce on the server

**What:** a waiting page alone protects nothing; anyone can call the API directly.
**Where:** `BookingService` asks `WaitingRoomService.mayShop`.
**Interview:** alternative: a signed pass (JWT) that the gateway can check without Redis. But it can't be taken back early, and we give the place away right after checkout.

Phase 9 built. PLAN.md items the user may tick: all Phase 9 items. The active ⏸ marker is in `phase-10-resilience.md`.
