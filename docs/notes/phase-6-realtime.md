# Phase 6: Real-time Seat Updates (build log + concepts)

> Build-first mode. **Concepts** = study list for after the project and for interviews:
> what it is · where it's used here · interview angles.

## Build log

### Live seat updates ✅ (2026-12-23)

```text
hold / book / release → Redis `seat-changes` → SeatChangeSubscriber (every instance)
  → SeatUpdateBroadcaster (collects 200 ms) → SeatViewer (one per browser) → useLiveSeats → map
```

- **Message:** `{"seats":{"HELD":[42,43]}}`. Only the latest status per seat is sent. Empty `seats` = heartbeat (every 25 s).
- **One outbox and one virtual thread per browser** (`SeatViewer`): a socket write blocks when the browser reads slowly, and a shared sender would then delay everybody. Outbox full (50 messages) → disconnected; the browser comes back and reloads.
- **Dead connections:** the server drops a browser that stops answering pings; the browser reconnects after 60 s of silence.
- **When polling stops:** the page keeps polling every 2 s until the socket has been open for 5 s. A change made just before connecting is in no message, and a cached status may be a few seconds old. Changes of the last 10 s are also re-applied on every loaded status.
- **Reconnect:** random delay, doubling up to 30 s.
- **Expiry sweep every 5 s** (was 15 s): Redis frees an expired seat by itself, but viewers only hear about it from the sweep.
- **Scheduler pool of 3:** with the default single thread, a slow sweep would delay the 200 ms sends.
- **nginx:** its own location with the `Upgrade` headers, before the cached one. `proxy_connect_timeout 1s`: with the default 60 s, killing an instance made one request hang for 38 s; now ~1 s.

**Measured** (one laptop, two backend instances, 10 holds, all made through instance 1):

| | Result |
| --- | --- |
| 2,000 viewers, half on each instance | p50 210 ms, p99 383 ms, max 385 ms; 0 of 20,000 messages missed |
| 2,000 viewers through nginx | p50 184 ms, p99 344 ms, 0 missed |
| One instance restarted | its viewers were live again within 6 s |
| 60K-seat map, 200 changes a second | ~5 messages a second, main thread never blocked > 50 ms |

Try it: `node scripts/ws-demo.mjs` in `backend/`. From Windows it tops out near 2,000 connections (Docker Desktop's port forwarding, not the backend).

## Plan (approved 2026-12-23)

1. **Backend WebSocket** `/api/v1/matches/{id}/seat-updates`, one group per match, fed by the Phase 4 `seat-changes` channel (D-026).
2. **Sale rush:** at most one message per match every 200 ms; drop slow readers; heartbeat to find dead connections.
3. **Frontend:** apply changes, reconnect with random delays, poll every 2 s while the socket is down.
4. **Correct map:** connect, then load the full status, then re-apply recent changes. Reload after a reconnect and every 30 s (D-027). Expiry sweep every 5 s.
5. **Two backend instances** behind nginx.
6. **Checks:** tests, a two-browser test, ~2,000 connections, docs.

## Concepts

### WebSocket

**What:** one long-lived two-way connection. Starts as an HTTP GET with `Upgrade: websocket`, answered by `101 Switching Protocols`.
**Where:** `SeatUpdatesSocket` (server), `lib/seats/live.ts` (browser).
**Interview:** vs polling (late, mostly empty answers), long polling, SSE (one way, plain HTTP, reconnects by itself). For one-way data SSE is a fair answer; know why you'd still choose either.

### Fan-out across instances

**What:** a user's socket lives on one instance, but the change can happen on another; a shared channel tells them all.
**Where:** Redis Pub/Sub `seat-changes` → `SeatChangeSubscriber`.
**Interview:** the classic "how do you scale WebSockets?" question. No sticky sessions are needed: any instance can serve any viewer. Every instance receives every message; at large scale, use a channel per match.

### At-most-once delivery and reconciliation

**What:** Pub/Sub doesn't store messages: whoever is disconnected misses them. Reconciliation = regularly replace your copy with the full truth.
**Where:** the 30 s reload (D-027).
**Interview:** alternatives: numbered messages with gap detection, or Redis Streams / Kafka (stored, replayable). "Push for speed, pull for correctness."

### Snapshot + deltas

**What:** load the full state once, then apply changes.
**Where:** `useLiveSeats`: the 5 s overlap and `createRecentChanges`.
**Interview:** the race between the two: a change falls after the snapshot but before the subscription. Fix: subscribe first, then load, then re-apply.

### Batching (coalescing)

**What:** collect changes briefly and send one message.
**Where:** `SeatUpdateBroadcaster.flush`, every 200 ms.
**Interview:** 500 changes/s × 10,000 viewers = 5 million messages/s; batched, 50,000. Cost: up to 200 ms delay.

### Backpressure

**What:** what to do when the receiver is slower than the sender: buffer, drop or disconnect. Never buffer without a limit.
**Where:** the bounded outbox in `SeatViewer`.
**Interview:** unbounded queues turn one slow client into an out-of-memory crash for everyone.

### Virtual threads

**What:** cheap JVM threads; a blocked one frees its OS thread. Like `await` in Node, but the code looks blocking.
**Where:** one writer per connection in `SeatViewer`.
**Interview:** good for many tasks that wait; no help for CPU work.

### Heartbeat

**What:** a small regular message that proves the connection is alive. TCP can take minutes to notice a vanished phone.
**Where:** ping/pong for the server; the empty message for the browser, because JS can't see pings.
**Interview:** it also keeps proxies from closing an idle connection (nginx: 60 s).

### Exponential backoff with jitter

**What:** wait longer after each failure, plus randomness.
**Where:** `reconnectDelay`.
**Interview:** without jitter, a restart makes every client return in the same second (thundering herd).

### WebSocket security

**What:** CORS doesn't apply to WebSockets; the server must check `Origin` itself if the socket relies on cookies (cross-site WebSocket hijacking).
**Where:** `SeatUpdatesConfig` allows any origin, because the data is public.
**Interview:** browsers can't set headers on a WebSocket; auth goes in a cookie, a first message or a short-lived ticket.

## Status

Phase 6 built. PLAN.md items the user may tick: all 3 Phase 6 items. The active ⏸ marker is in `phase-7-microservices.md`.
