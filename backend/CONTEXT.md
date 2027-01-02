# Backend Context (living map)

> Short, current snapshot for a new session. Replace stale info and don't append history.

## Status

- **Current phase:** 13 (Kubernetes, monitoring). Steps 1 to 5 of 8 are built: metrics, traces, the apps in Kubernetes, autoscaling. Reviews of phases 10–12 are open. Build-first mode since 2026-12-23.
- **Done:** Phases 1–12 (schema and APIs, checkout, Redis holds, frontend, WebSocket, login and gateway, messaging and payments, rate limits and waiting room, circuit breakers, read replica and backups, CI and rolling deployment). Admin create, edit, delete and cancel (D-067 to D-069). Razorpay is optional and postponed. Tests: messaging 10, main 141, payment 19, notification 3, auth 7, gateway 12.
- **Next step:** step 6, see "Resume here" in `../docs/notes/phase-13-kubernetes-monitoring.md` (plan, build log, concepts).

## Versions

- Java 25 (LTS; built with the local JDK 27 via `--release 25`) · Spring Boot 4.2.1 · Maven 3.10 · Postgres 18 · Redis 8 · RabbitMQ 4.3
- No Lombok, on purpose: so the JPA details stay visible.

## How to run

- Step-by-step guide with 17 demos (expected results, interview lines); update it when behaviour changes: `../docs/RUN_AND_BENCHMARK.md`.
- Open `backend/` in IntelliJ. The aggregator `pom.xml` imports all services and the `messaging` library.
- **All five, in this order:** `TicketingApplication` (8080, also starts the infrastructure), `AuthApplication` (8081), `PaymentApplication` (8082), `NotificationApplication` (8083), `GatewayApplication` (8000). The frontend talks only to the gateway.
- The OTP is printed in auth-service's log. Scripts and browser tests need `AUTH_OTP_FIXED_CODE=000000` (set in Compose).
- **Crowd, waiting room, bot:** `node scripts/crowd-demo.mjs [people] [places]`, against Compose. Against IntelliJ the login limit (30 at once per IP) stops it and the race demo, unless the gateway runs with `RATE_LIMIT_LOGIN_PER_SECOND=1000` and `RATE_LIMIT_LOGIN_BURST=5000`.
- **Slow dependencies:** `node scripts/resilience-demo.mjs`, Compose only (it pauses Redis). `BREAKERS=false` for main-service and payment-service turns the breakers off, to compare.
- **Database:** `replica-demo.mjs`, `restore-drill.mjs`, `partition-lab.mjs`, `pool-bench.mjs` in `scripts/`. Backup: `docker compose exec postgres sh /scripts/backup.sh full|incr`.
- **Deploy** (production-like, project `ticketing-prod`, same ports as development, so stop that first): `node scripts/deploy.mjs <full commit id>`; an older id rolls back; `status` lists them. Images come from CI (`ghcr.io/hiteshd007/ticket-booking-flash-sale`). Demo: `scripts/deploy-demo.mjs`.
- **Payment cases:** `node scripts/pay-demo.mjs [case …]` (`SERVER=http://localhost:8000` for IntelliJ).
- `mvn` inside one service's folder needs the library installed first: `mvn -f messaging install -DskipTests`, again after each change to it. IntelliJ and `mvn` from `backend/` don't.
- Main-service alone: run `TicketingApplication`, or `mvn spring-boot:run` in `main-service/`. Boot runs `docker compose up` on `backend/compose.yaml` (infra only) and leaves the containers running (`start-only`).
- **Everything in Docker:** `docker compose --profile app up -d --build` in `backend/` → http://localhost:8090 (behind the `app` profile). Only nginx has a public port.
- **Kubernetes:** `node scripts/k8s.mjs up <commit id | dev>` → http://localhost:8090; `stop`, `delete`. `dev` = the images from `docker compose --profile app build`. Needs k3d (`winget install k3d.k3d`). Look inside: `kubectl -n ticketing get pods`. Not at the same time as a Compose stack (same ports).
- Infra only, by hand: `docker compose up -d` in `backend/`.
- Tests: `mvn verify` from `backend/`. Uses Testcontainers, so Docker must be running.
- Alternative: `TestTicketingApplication` (in test sources) runs the app against Testcontainers instead of compose.
- **Two instances:** add `--scale main-service=2`. The gateway notices new instances within 5 s.
- Live update demo: `node scripts/ws-demo.mjs [viewers] [server ...]` (books and releases seats for the seed user).
- Race demo over HTTP: `./scripts/race-demo.sh [requests] [seatIndex] [server]` (app running) → 1 × 201, rest 409.
- Health: `GET http://localhost:8080/actuator/health` · Swagger UI: `http://localhost:8080/swagger-ui.html`

## Services / modules

| Service | Port | Purpose | Status |
| --- | --- | --- | --- |
| api-gateway (Spring Cloud Gateway) | 8000 | the only way in: routing, token check, rate limits (Redis), load balancing | built |
| auth-service (own database `auth`) | 8081 | phone OTP, sessions, JWTs | built |
| main-service (modular monolith, D-009, D-028) | 8080 | matches, seats, bookings | built |
| payment-service (own database `payment`) | 8082 | payments, webhooks, refunds | built |
| notification-service (own database `notification`) | 8083 | ticket and refund messages, to its log (D-041) | built |
| fake-gateway (`infra/`, Node) | 9100 | plays the payment company (D-039). **Keep it**, also after adding Razorpay (D-043) | built |

## Structure

```text
backend/
├── pom.xml                  aggregator only (packaging=pom); lists the services
├── observability/           shared LIBRARY: Prometheus metrics, OpenTelemetry traces; `observability.yaml` is imported by every service
├── messaging/               shared LIBRARY (D-042): outbox, relay, consumer wrapper. Plumbing only, no events
├── payment-service/         com.cricket.payment: PaymentStore (transactions), PaymentService (gateway calls), PaymentCheckJob, gateway/ (GatewayCalls = retry + breaker)
├── notification-service/    com.cricket.notification: listeners → NotificationSender (log)
├── Dockerfile               all Java services (`--build-arg SERVICE=…`): Maven/JDK 25 build → layered jar on JRE 25 alpine, non-root
├── compose.deploy.yaml      on top of compose.yaml: registry images, secrets, no dev shortcuts
├── compose.k8s.yaml         on top of both: what stays outside the Kubernetes cluster (D-062). The apps are in ../k8s/apps
├── secrets/                 made by scripts/secrets.mjs, ignored by git
├── compose.yaml             Postgres + read replica, Redis, RabbitMQ, fake gateway; profile `app` adds the services, frontend, nginx; networks `edge`, `backend`, `outside`; project name `ticketing`
├── api-gateway/             routes in application.yaml; SecurityConfig, RateLimitFilter (429), RetryReadsFilter, UpstreamDownHandler (503)
├── auth-service/            com.cricket.auth: AuthController, otp/, session/, token/, user/
└── main-service/
    ├── compose.yaml         shim that `include`s ../compose.yaml (so Boot finds it from either working dir)
    ├── pom.xml              Spring Boot parent 4.2.1
    └── src/main/
        ├── java/com/cricket/ticketing/
        │   ├── TicketingApplication.java
        │   ├── common/{exception,config,api}/   shared; never imports from a feature (D-011); also `lock/` (RedisLock), `resilience/` (CircuitBreakers), `tx/` (TxCallbacks), `replica/` (@FromReplica, lag check), `security/` (SecurityConfig, @CurrentUserId)
        │   └── {match,seat,booking,waitingroom}/{entity,repository,service,controller,dto}/
        └── resources/
            ├── application.yaml
            ├── redis/           Lua scripts: hold and release seats, waiting room (place, admit)
            ├── db/migration/    Flyway schema (V1__schema.sql)
            └── db/seed/         dev/test data (V1_1__seed_dev.sql); drop from flyway.locations in prod
```

Package by feature, so a module can become a service later. Base exceptions go in `common/exception`; domain exceptions stay in their own feature and extend them (D-011).

**Module dependencies go one way: `booking → match, seat, waitingroom` · `waitingroom → match` · `match → seat`.** Modules call each other's public services and DTOs, never repositories. Seat never calls up (it finds a match's stadium through `match_seats`). Keep it acyclic.

## API endpoints

| Method | Path | Purpose |
| --- | --- | --- |
| POST | /api/v1/auth/otp | `{phone}` → 202; 429 `OTP_TOO_SOON` / `OTP_LIMIT` |
| POST | /api/v1/auth/login | `{phone, code}` → access token + user, refresh cookie; 401 `INVALID_OTP` |
| POST | /api/v1/auth/refresh, /logout | use the cookie |
| GET | /actuator/health | health check, incl. db; not Redis or RabbitMQ (the app works without them) |
| GET | /api/v1/matches?from=&page=&size= | upcoming matches with venue and sale status, paged (`PageResponse`) |
| GET | /api/v1/matches/top?limit= | all-time top sellers (Redis ZSET); `[]` if Redis is down |
| GET | /api/v1/matches/{id} | detail + stadium (layoutVersion) + sales + refund policy |
| GET | /api/v1/matches/{id}/prices | block base price + active-sale finalPrice |
| GET | /api/v1/stadiums/{id}/layout?v= | stand → block → row → seats (index, number, type, active); no x/y yet (Phase 5) |
| GET | /api/v1/matches/{id}/seat-status | binary, 2 bits/seat (`SeatStatusCodec`): Postgres + live Redis holds, cached 1 s per instance |
| WS | /api/v1/matches/{id}/seat-updates | live changes, `{"seats":{"HELD":[42]}}`; empty = heartbeat |
| GET, POST | /api/v1/admin/stadiums | list with `hasMatches` / create stadium (capacity 0) |
| PUT, DELETE | /api/v1/admin/stadiums/{id} | name and place (a new name bumps layoutVersion) / delete; 409 `STADIUM_IN_USE` |
| PUT | /api/v1/admin/stadiums/{id}/layout | replace layout, assign seat_index; 409 `LAYOUT_IN_USE` once a match exists |
| GET | /api/v1/admin/matches?past=&page=&size= | every status, never cached |
| GET | /api/v1/admin/matches/{id} | `{match, prices, editable, deletable}` |
| POST | /api/v1/admin/matches | create match + match_seats, optionally `prices` for every block (one tx); 422 without a layout; 409 `STADIUM_BUSY` |
| PUT, DELETE | /api/v1/admin/matches/{id} | teams and time, until somebody has a live booking / delete, if never booked; 409 `MATCH_HAS_BOOKINGS` |
| POST | /api/v1/admin/matches/{id}/cancel | cancel; BookingExpiryJob then ends and refunds its bookings (D-067) |
| PUT | /api/v1/admin/matches/{id}/block-prices | upsert block prices |
| POST | /api/v1/admin/matches/{id}/sales | create sale (may overlap, D-020) |
| PUT, DELETE | /api/v1/admin/matches/{id}/sales/{saleId} | change / delete, also while it is open |
| PUT | /api/v1/admin/matches/{id}/refund-policy | replace tiers (needs a 0-hour tier, non-increasing %) |
| GET | /api/v1/admin/matches/{id}/stats | seats sold and revenue, in total and per block (A5); from the replica |
| PATCH | /api/v1/admin/matches/{id}/seats | block/unblock by seat_index (AVAILABLE ↔ BLOCKED only) |
| POST | /api/v1/bookings | checkout: token + `Idempotency-Key` header, `{matchId, seatIndexes}` → 201 / 200 replay / 409 / 422 / 503 (Redis down) |
| GET | /api/v1/bookings/{id} | owner only (others get 404) |
| POST | /api/v1/bookings/{id}/release | free seats early (204, idempotent) |
| POST | /api/v1/bookings/{id}/payments | → `{paymentId, checkoutUrl, payBy}`; 409 `BOOKING_NOT_PAYABLE` / `PAYMENT_TOO_LATE`, 503 `PAYMENT_UNAVAILABLE` |
| POST | /api/v1/webhooks/payment | payment gateway → payment-service; signed, no token |
| GET | /api/v1/payments?bookingId= | the caller's payments for a booking, newest first (payment-service) |
| POST | /internal/payments | main-service → payment-service only; no gateway route |
| GET | /api/v1/matches/{id}/waiting-room | `{enabled, opensAt}`, public, cached 2 s |
| POST | /api/v1/waiting-rooms/{matchId}/join | → place: `state` NO_ROOM / NOT_JOINED / WAITING / ADMITTED, `ahead`, `shoppingUntil`, `pollAfterMs`. Repeating keeps the place |
| GET | /api/v1/waiting-rooms/{matchId} | the same, without joining; keeps an admitted user's place |
| GET, PUT, DELETE | /api/v1/admin/matches/{id}/waiting-room | settings / `{opensAt, maxActive}`: switch on or change (queue kept) / switch off |
| GET | /api/v1/me/bookings | history, newest first |

**Database busy:** 503 `DATABASE_BUSY` after 2 s without a free connection.

**Rate limits:** any path can answer 429 `RATE_LIMITED` (gateway). With a waiting room, checkout can answer 409 `NOT_ADMITTED`.

**Auth:** `Authorization: Bearer <access token>`. Public: GET matches and stadiums, `/auth/**`. `/admin/**` needs role ADMIN. Everything else needs a token (closed by default). Swagger UI has an Authorize button. Admin sales take `scope` ALL/BLOCKS/SEATS + `endsAt` or `durationMinutes`; `/prices` returns `activeSales[]` + per-block `blockFinalPrice` (best discount, D-020).

## DB schema (summary)

- All tables in `V1__schema.sql`. Enums = varchar + CHECK. Real FKs inside a database; in JPA, cross-module references are plain UUIDs, same-module ones LAZY `@ManyToOne`.
- Key guards: `UNIQUE (stadium_id, seat_index)` (via denormalized `seats.stadium_id`), `sales_no_overlap` EXCLUDE (btree_gist), `match_seats` CHECK BOOKED ⇔ booking_id set, partial index on pending bookings' `expires_at`.
- V2: `match_seats` HELD + `version` (holds point at the pending booking; expiry = `bookings.expires_at`, D-018); `bookings.idempotency_key` + `request_hash` (unique per user); `sales.scope` + `sale_blocks` / `sale_seats`; `sales_no_overlap` dropped.
- V3: `users` moved to auth-service's database; `bookings.user_id` has no FK.
- V4: `outbox` (events waiting for RabbitMQ), `processed_events` (events already handled).
- V5: `payments` moved to payment-service; `bookings.payment_id` = the payment that confirmed it.
- V6: `waiting_rooms` (a row = the match has one).
- V7: `outbox.traceparent` (also V2 in payment and notification).
- `payment` database: `payments` (at most one open per booking), `outbox`, `processed_events`.
- `auth` database: `users`, `sessions` (hash of the refresh token).
- `stadiums.layout_version` is bumped on every layout import (versioned, CDN-cacheable layout URL).
- Seed ids: stadium `…a001`, match `…b001`, admin `…c001` (+919000000001), user `…c002` (+919000000002) (all `00000000-0000-0000-0000-` prefix). 1,920 seats, 12 blocks.

## Redis keys

| Key | Type | Use |
| --- | --- | --- |
| `hold:{matchId}:<seatIndex>` | string = bookingId, TTL 10 min | the seat hold (braces are literal: cluster hash tag) |
| `holds:{matchId}` | ZSET seatIndex → expiry ms | list a match's live holds |
| `match-prices::<matchId>` | JSON, TTL 10 s | prices cache |
| `leaderboard:seats-sold` | ZSET matchId → seats | `/matches/top` |
| `lock:booking-expiry` | string token, TTL 1 min | one sweeper at a time |
| `otp:<phone>`, `otp-delay:<phone>`, `otp-count:<phone>` | hash / string, TTL | auth-service: code and limits |
| `queue:{matchId}` | ZSET userId → order | waiting; below 1 = joined early (random), from 1 on = arrival number (`seq:{matchId}`) |
| `active:{matchId}`, `deadline:{matchId}` | ZSET userId → ms | admitted: place kept until (moves with each poll) / shopping ends (fixed) |
| `request_rate_limiter.{<limit>.<client>}.*` | string, TTL | token buckets (gateway) |
| `seat-changes` | Pub/Sub channel | `{matchId, status, seatIndexes}` → every instance → its WebSocket viewers |

## Events (RabbitMQ)

- One topic exchange, `ticketing.events`; routing key = event type. Each service has its own record per event; only the JSON is shared.
- `payment.captured` (payment → main) · `booking.rejected` (main → payment, refund) · `booking.confirmed` (main → notification) · `payment.refunded` (payment → notification).
- **Publish:** `Outbox.publish(type, payload)` inside a transaction. Never send to RabbitMQ directly.
- **Consume:** declare `EventQueues.consumerQueue("main-service.<purpose>", types…)` as a `Declarables` bean; in a `@RabbitListener` that takes a `Message`, call `EventConsumer.process(…)`.
- Failures: `<queue>.retry` (5 s, 24 tries), then `<queue>.dead`. Changing `messaging.retry-delay` needs the `.retry` queues deleted first.
- Web UI: http://localhost:15672 (`ticketing` / `secret`).

## Errors

- Every error is a `ProblemDetail` with an extra `code` (e.g. `MATCH_NOT_FOUND`). Throw `NotFoundException` (404), `ConflictException` (409), `GoneException` (410), `BusinessRuleException` (422) or `ServiceUnavailableException` (503), or a feature subclass of one. `@Valid` failures → 400 with `errors[]`.

## Gotchas / notes

- **Ports 5432 and 6379 are taken** by a native Postgres 18 service and a native redis-server on this machine. The compose host ports are **5433** (Postgres), **5434** (its replica) and **6380** (Redis). DB admin: `ticketing` / `secret`. Each service has its own login and database (`main_service` → `ticketing`, `auth_service` → `auth`, `payment_service` → `payment`, `notification_service` → `notification`; password `secret`).
- `ddl-auto: validate`: a schema change needs a new migration **and** an entity change, or the app won't start. Never edit an applied migration; add `V2__…`.
- `new SeatEntity(block, …)` reads the stadium id via `block.getStand().getStadium()`, so build the layout graph in memory (or inside a transaction).
- Integration tests extend `IntegrationTest` (same annotations → one cached context, one set of containers; `@Transactional` rollback per test). Unit tests use plain `new Service(mocks)`.
- **Hold strategies:** `booking.lock-strategy` = redis (default) | conditional | pessimistic | optimistic (`seat/service/hold/`). With redis, a held seat is still AVAILABLE in `match_seats`. Don't switch while holds are live: the Postgres strategies can't see Redis holds (confirm still prevents double booking). `NaiveHoldStrategy` lives in src/test only.
- **Redis goes through a circuit breaker** (`RedisBreakerConfig`): inject `StringRedisTemplate` as usual and catch `DataAccessException`. `redisWithoutBreaker` is only for undoing a hold that may have run. In tests, `breaker.reset()` after opening it.
- **Read replica** (port 5434, D-051): put `@FromReplica` on a service method, outside a transaction, if its answer may be 5 s old. Never for seat status, prices, layout, or what a user just changed. `false` for `replica.enabled` turns it off (tests do). It's a whole-server copy, so migrations arrive by themselves.
- `SalesStatsRepository` joins the seat module's tables on purpose: the only exception to the module rule, for a report.
- Hikari's `connection-timeout` is a plain number in ms: `2s` stops the app from starting.
- Scripts in `../infra/postgres` run inside Linux containers: keep LF line endings.
- **Retries** (D-049): GETs at the API gateway; payment-service → payment company; main → payment-service only if it couldn't connect. Don't add another layer. Keep the timeouts nested: 10 s > 6 s > 3.9 s.
- Never call the payment gateway inside a transaction (`PaymentStore` vs `PaymentService`).
- Every native UPDATE on `match_seats` must bump `version` (optimistic strategy relies on it).
- `SeatHoldService` writes are `Propagation.MANDATORY`: call them inside the booking transaction (`BookingWriter`).
- Redis side effects of a transaction go through `TxCallbacks` (after commit / after rollback), never inline.
- Cache advice runs outside `@Transactional` (`CacheConfig`, order 0), so evictions happen after the commit. `immediateWrites` in `RedisBreakerConfig` makes the app wait for them; Spring's default only sends them.
- `IntegrationTest` flushes Redis and the seat-status cache before each test. After-commit callbacks never run inside a rolled-back test: use `NOT_SUPPORTED` (see `RedisHoldTest`).
- `BookingWriter` (transactional) is separate from `BookingService` on purpose (self-invocation; idempotency race recovery after rollback).
- **Seat updates:** `SeatUpdateBroadcaster` (collects 200 ms) → `SeatViewer` (outbox + virtual thread per browser). Any new code that changes seat status must publish a `SeatChange`, or viewers see it only at the 30 s reload.
- Don't start two Testcontainers test JVMs in the same instant: Docker detection fails ("Could not find a valid Docker environment"). Stagger them.
- Tests use real signed tokens (`TestTokens`), no mocked users.
- `target/` can be rebuilt by an open editor during a test run → strange "not a managed type", missing-class (`…$1`) errors or 500s. Run `mvn clean verify`.
- Jobs are off in tests: `waiting-room.admission-job.enabled` (call `WaitingRoomService.admitAll()`), `booking.expiry-job.enabled` (call `BookingWriter.expireBatch()`), `messaging.relay.enabled` (call `OutboxRelay.sendBatch()`).
- Tests that need real commits/rollbacks (`ConcurrencyTest`, `BookingFlowTest`) use `Propagation.NOT_SUPPORTED` + `TestData.resetBookings(jdbc, redis)`.
- Time comes from the injected `Clock` bean (`common/config/TimeConfig`), never `Instant.now()` in services.
- `open-in-view: false`: lazy loading outside a service transaction throws an error (on purpose).
- After changing `compose.yaml`, run `docker compose up -d` in `backend/`. `start-only` won't recreate containers that are already running.
- Compose project is `ticketing` (volume `ticketing_pgdata`). The old root-level volume `ticketbookingflashsale_pgdata` is unused (seed data only) and can be removed.
- An event no queue wants stays in the outbox and is retried every 5 min. Normal until notification-service has run once.
- All Java images build from `backend/`, in one shared build stage: changing one service recompiles all, but only its own image changes.
- **Old and new versions run side by side** during a deployment: a migration may only add. Remove or rename a column in a later release, once nothing uses it.
- main-service drains for 5 s before it stops (`DrainBeforeShutdown`, 0 s outside Docker). Keep the gateway's `max-idle-time` (3 s) below that.
- **Metrics:** `/actuator/prometheus` on every service, private network only. Never use an id as a tag. Outbox gauges come from the database: `max()`, not `sum()`.
- **Traces:** a `RestClient` built by hand needs `.observationRegistry(…)`, or the trace ends there. Nothing is exported until `MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT` is set. `observability.yaml` wins over a service's own `application.yaml`.
- **A new setting** goes into both `compose.yaml` and `k8s/apps/kustomization.yaml`; a new secret also into `SECRETS` in `k8s.mjs`. A new caller of a service needs a line in `network-policies.yaml`.
- Pool sizes in `k8s/apps/kustomization.yaml` add up to 95 of Postgres's 97 connections during a deployment. More pods or bigger pools: raise `max_connections` first.
- The gateway drops connections after 5 s (`max-life-time`); without it, new instances get almost no traffic.
- A new secret: `scripts/secrets.mjs`, `secrets:` in `compose.deploy.yaml` (target = Spring property name).
- `/actuator/metrics` is open inside the private network; the gateway doesn't route it.
- The library doesn't own tables: each service has `outbox` and `processed_events` in its own migrations. Change them everywhere, incl. the library's test `schema.sql`.
- The Docker build skips tests (Testcontainers needs Docker). Run `mvn verify` before building an image.
- Inside compose the app reaches `postgres:5432` / `redis:6379` (service names, container ports), not 5433/6380.
