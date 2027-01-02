# Interview Guide: Read the Project in 4 Days

The order to read the code in, what to be able to explain, and which demos to show. Written 2027-01-02.

- **Short on time?** Read [Day 1](#day-1-the-core-no-double-booking) and [Day 2](#day-2-payments-and-messaging), learn the [pitch](#2-the-pitch), and practise the [5-minute demo](#8-demo-to-show).
- ⭐ = read every line. The other files: read the class comment, then skim.
- Budget 2–3 hours a day, so OA practice still fits.

| Day | Topic | Outcome |
| --- | --- | --- |
| 1 | Big picture, checkout, locking | Explain why a seat can't be sold twice |
| 2 | Payments and messaging | Explain saga, outbox, idempotency |
| 3 | Traffic: waiting room, rate limits, live updates, login | Explain what happens when a sale opens |
| 4 | Failures, data, deployment + demo practice | Explain what happens when X dies |
| 5 | Buffer | Say the answers in section 7 out loud, run the demo again |

---

## 1. What's remaining

| Phase | Status | Remaining |
| --- | --- | --- |
| 0–11 | built | – |
| 12 Docker, CI/CD | built | First deployment of images published by CI; GitHub rule that CI must pass on `main` |
| 13 Kubernetes, monitoring | steps 1–5 of 8 built | Prometheus, Grafana, Loki, Tempo (6), alerts (7), demos and CI check of the Kubernetes files (8) |
| 14 Load testing | **not started** | k6/Gatling test, find bottlenecks, before/after numbers |

**Features not built:** cancelling a paid booking with a refund (F11; the refund policy is already stored), admin pages (admin is API only), Razorpay (optional), real SMS.

**For you:** the boxes and "Learnt" notes in [PLAN.md](PLAN.md) are all still empty. Ticking them as you read is a good self-test.

**Before the interview, don't build more.** Explaining what exists is worth more than Grafana. If you do have half a day, a small k6 test helps most, because "how much load does it take?" is a likely question.

---

## 2. The pitch

**30 seconds:**

> "It's a cricket ticket booking system for flash sales: thousands of people want the same seats in the same second. Seats are held atomically in Redis for 10 minutes, and Postgres has the final say, so a seat can't be sold twice. Payment runs in a separate service, connected by events through RabbitMQ with an outbox and automatic refunds. A waiting room and rate limits control the crowd, and circuit breakers keep browsing alive when a part fails."

**Draw this** (practise on paper):

```text
browser → nginx (cache) → API gateway → auth-service
             │            (rate limits)  main-service (2×) → Redis: seat holds, waiting room
             └→ Next.js                       │            → Postgres + read replica
                                         RabbitMQ
                                              │
                            payment-service ──┴── notification-service
```

**One booking, start to end.** If you can tell this without notes, you know the project:

1. The user picks seats. Nothing is locked yet.
2. **Checkout:** the gateway checks the token and the rate limit. main-service inserts a `PENDING_PAYMENT` booking, and a Lua script holds all seats or none.
3. After the commit, the change goes through Redis Pub/Sub to every instance, and over WebSocket to every viewer.
4. **Pay:** payment-service creates an order at the payment company and returns its pay page.
5. The company's **webhook** arrives. Payment → `CAPTURED`, and the event is saved in the outbox in the same transaction.
6. main-service gets `payment.captured`: seats → `BOOKED`, booking → `CONFIRMED`. If that's impossible, it publishes `booking.rejected`, and payment-service refunds.
7. notification-service writes the ticket message.

---

## Day 1: the core, no double booking

**Goal:** explain a checkout line by line.

**First, the big picture (30 min):** [README](../README.md) → [requirements](requirements.md) → [DECISIONS](DECISIONS.md): only D-004, D-006, D-008, D-009, D-010, D-019, D-022.

**Then the code, in this order:**

| # | File | Look for |
| --- | --- | --- |
| 1 | [V1__schema.sql](../backend/main-service/src/main/resources/db/migration/V1__schema.sql), [V2__booking_holds…sql](../backend/main-service/src/main/resources/db/migration/V2__booking_holds_and_dynamic_sales.sql) | `seats` (the stadium) vs `match_seats` (one row per match and seat); the unique idempotency key |
| 2 | [BookingController](../backend/main-service/src/main/java/com/cricket/ticketing/booking/controller/BookingController.java) | thin; `Idempotency-Key` header |
| 3 ⭐ | [BookingService](../backend/main-service/src/main/java/com/cricket/ticketing/booking/service/BookingService.java) | `create()`: waiting room check **before** the transaction; what happens when the same key arrives twice |
| 4 ⭐ | [BookingWriter](../backend/main-service/src/main/java/com/cricket/ticketing/booking/service/BookingWriter.java) | `create()`: lock → idempotency → limits → insert → hold → price. Why it's a separate class (Spring proxy) |
| 5 ⭐ | [SeatHoldService](../backend/main-service/src/main/java/com/cricket/ticketing/seat/service/SeatHoldService.java) | `MANDATORY` transactions; Redis is touched only after the commit |
| 6 ⭐ | [RedisHoldStrategy](../backend/main-service/src/main/java/com/cricket/ticketing/seat/service/hold/RedisHoldStrategy.java) | Redis first, **then** Postgres, and why that order; undo after a rollback |
| 7 ⭐ | [hold-seats.lua](../backend/main-service/src/main/resources/redis/hold-seats.lua), [release-seats.lua](../backend/main-service/src/main/resources/redis/release-seats.lua) | 22 lines you should know by heart |
| 8 ⭐ | [MatchSeatRepository](../backend/main-service/src/main/java/com/cricket/ticketing/seat/repository/MatchSeatRepository.java) | `holdIfAvailable` and `confirmForBooking`: the final guard |
| 9 | [Conditional](../backend/main-service/src/main/java/com/cricket/ticketing/seat/service/hold/ConditionalUpdateHoldStrategy.java), [Pessimistic](../backend/main-service/src/main/java/com/cricket/ticketing/seat/service/hold/PessimisticHoldStrategy.java), [Optimistic](../backend/main-service/src/main/java/com/cricket/ticketing/seat/service/hold/OptimisticHoldStrategy.java), [Naive](../backend/main-service/src/test/java/com/cricket/ticketing/seat/service/hold/NaiveHoldStrategy.java) | four ways to lock; the naive one is the bug |
| 10 | [BookingEntity](../backend/main-service/src/main/java/com/cricket/ticketing/booking/entity/BookingEntity.java) | the allowed state changes |
| 11 | [BookingExpiryJob](../backend/main-service/src/main/java/com/cricket/ticketing/booking/service/BookingExpiryJob.java), [RedisLock](../backend/main-service/src/main/java/com/cricket/ticketing/common/lock/RedisLock.java), [TxCallbacks](../backend/main-service/src/main/java/com/cricket/ticketing/common/tx/TxCallbacks.java) | expiry, distributed lock, "after commit" |
| 12 | [ConcurrencyTest](../backend/main-service/src/test/java/com/cricket/ticketing/booking/service/ConcurrencyTest.java) | 50 buyers, 1 seat |

**Theory:** [phase 3 notes](notes/phase-3-booking-locking.md) and [phase 4 notes](notes/phase-4-redis.md), the "Concepts" parts. If Spring itself feels shaky: [phase 1 notes](notes/phase-1-main-service.md) (IoC, proxies).

**Run:** `ConcurrencyTest` in IntelliJ (▶ next to the class, Docker running). The naive version sells one seat about 10 times.

**Check yourself:**
- Redis restarts and forgets a hold. Why is the seat still not sold twice?
- Why not just `SELECT … FOR UPDATE`?
- What if the app crashes right after the Lua script ran?

---

## Day 2: payments and messaging

**Goal:** explain how two databases agree without a shared transaction.

| # | File | Look for |
| --- | --- | --- |
| 1 | [PaymentClient](../backend/main-service/src/main/java/com/cricket/ticketing/booking/service/PaymentClient.java) | main-service → payment-service: timeout, retry, breaker, bulkhead |
| 2 | [PaymentController](../backend/payment-service/src/main/java/com/cricket/payment/PaymentController.java) | start a payment; the webhook |
| 3 ⭐ | [PaymentService](../backend/payment-service/src/main/java/com/cricket/payment/PaymentService.java) | calls the payment company, **outside** any transaction |
| 4 ⭐ | [PaymentStore](../backend/payment-service/src/main/java/com/cricket/payment/PaymentStore.java) | the transactions; `captured()` saves payment and event together; `claimDue()` |
| 5 ⭐ | [PaymentEntity](../backend/payment-service/src/main/java/com/cricket/payment/PaymentEntity.java) | the state machine that makes a second webhook harmless |
| 6 | [FakeGateway](../backend/payment-service/src/main/java/com/cricket/payment/gateway/FakeGateway.java), [GatewayCalls](../backend/payment-service/src/main/java/com/cricket/payment/gateway/GatewayCalls.java) | webhook signature (HMAC); retry + breaker |
| 7 ⭐ | [Outbox](../backend/messaging/src/main/java/com/cricket/messaging/Outbox.java), [OutboxRelay](../backend/messaging/src/main/java/com/cricket/messaging/OutboxRelay.java) | save the event, send it later; `SKIP LOCKED` |
| 8 ⭐ | [EventConsumer](../backend/messaging/src/main/java/com/cricket/messaging/EventConsumer.java) | skip repeats, retry, dead-letter queue |
| 9 | [EventQueues](../backend/messaging/src/main/java/com/cricket/messaging/EventQueues.java) | how the queues are wired |
| 10 ⭐ | [PaymentCapturedListener](../backend/main-service/src/main/java/com/cricket/ticketing/booking/service/PaymentCapturedListener.java) → `paymentCaptured()` in [BookingWriter](../backend/main-service/src/main/java/com/cricket/ticketing/booking/service/BookingWriter.java#L153) | confirm, or reject with a reason |
| 11 | [BookingRejectedListener](../backend/payment-service/src/main/java/com/cricket/payment/BookingRejectedListener.java), [PaymentCheckJob](../backend/payment-service/src/main/java/com/cricket/payment/PaymentCheckJob.java) | the refund; the job that finds lost webhooks |
| 12 | [notification EventListeners](../backend/notification-service/src/main/java/com/cricket/notification/EventListeners.java) | the last step |

**Theory:** [phase 8 notes](notes/phase-8-queues-payments.md), all of it. **Run:** demo 10 (`pay-demo.mjs`).

**Check yourself:**
- The app crashes after the database commit but before RabbitMQ gets the event. What happens?
- The webhook comes twice. And if it never comes?
- Why choreography and not an orchestrator? Why not two-phase commit?

---

## Day 3: surviving the crowd

**Goal:** explain what happens in the first minute of a sale.

| Topic | Files | Look for |
| --- | --- | --- |
| Gateway | [routes (application.yaml)](../backend/api-gateway/src/main/resources/application.yaml), [SecurityConfig](../backend/api-gateway/src/main/java/com/cricket/gateway/SecurityConfig.java), [RateLimitFilter](../backend/api-gateway/src/main/java/com/cricket/gateway/RateLimitFilter.java) ⭐ | token bucket per user; Redis down → requests pass |
| Waiting room | [WaitingRoomService](../backend/main-service/src/main/java/com/cricket/ticketing/waitingroom/service/WaitingRoomService.java) ⭐, [waiting-room.lua](../backend/main-service/src/main/resources/redis/waiting-room.lua), [admit-waiting.lua](../backend/main-service/src/main/resources/redis/admit-waiting.lua) ⭐ | sorted set as a queue; a cap that holds with many instances |
| Reading seat status | [SeatStatusController](../backend/main-service/src/main/java/com/cricket/ticketing/seat/controller/SeatStatusController.java), [SeatStatusCache](../backend/main-service/src/main/java/com/cricket/ticketing/seat/service/SeatStatusCache.java), [SeatStatusCodec](../backend/main-service/src/main/java/com/cricket/ticketing/seat/service/SeatStatusCodec.java) | 2 bits per seat, cached for 1 second |
| Live updates | [SeatChangePublisher](../backend/main-service/src/main/java/com/cricket/ticketing/seat/service/SeatChangePublisher.java) → [SeatChangeSubscriber](../backend/main-service/src/main/java/com/cricket/ticketing/seat/service/SeatChangeSubscriber.java) → [SeatUpdateBroadcaster](../backend/main-service/src/main/java/com/cricket/ticketing/seat/service/SeatUpdateBroadcaster.java) ⭐ → [SeatViewer](../backend/main-service/src/main/java/com/cricket/ticketing/seat/service/SeatViewer.java) | Pub/Sub to all instances; changes collected for 200 ms; slow browsers dropped |
| CDN | [nginx.conf](../infra/nginx/nginx.conf), [LayoutController](../backend/main-service/src/main/java/com/cricket/ticketing/seat/controller/LayoutController.java) | the layout is cached for a year, its version is in the URL |
| Prices | [SalePricingService](../backend/main-service/src/main/java/com/cricket/ticketing/match/service/SalePricingService.java) | the best discount wins; one place for display and checkout |
| Login | [AuthController](../backend/auth-service/src/main/java/com/cricket/auth/AuthController.java), [OtpService](../backend/auth-service/src/main/java/com/cricket/auth/otp/OtpService.java), [SessionService](../backend/auth-service/src/main/java/com/cricket/auth/session/SessionService.java) ⭐, [AccessTokens](../backend/auth-service/src/main/java/com/cricket/auth/token/AccessTokens.java) | JWT signed with a private key; refresh token works once |
| Frontend | [seat-picker.tsx](../frontend/components/seat-map/seat-picker.tsx), [live.ts](../frontend/lib/seats/live.ts) ⭐, [session.ts](../frontend/lib/api/session.ts), [checkout-key.ts](../frontend/lib/checkout-key.ts) | WebSocket with polling as fallback; where tokens are kept |

**Theory:** concepts in [phase 6](notes/phase-6-realtime.md), [phase 7](notes/phase-7-microservices.md), [phase 9](notes/phase-9-rate-limiting-waiting-room.md); [capacity estimation](notes/phase-0-foundations.md#7-capacity-estimation) for the classic system design question. For a frontend role, also [phase 5](notes/phase-5-frontend.md).

**Run:** demos 1, 4 and 11.

**Check yourself:**
- Why does the page reload everything every 30 seconds if it has a WebSocket?
- Why does main-service check the JWT again after the gateway did?
- Rate limiter with Redis down: let requests pass or refuse them? And seat holds? Why is the answer different?

---

## Day 4: failures, data, deployment

**Goal:** answer "what if X dies?" for every box in the diagram. Then practise the demo.

| Topic | Files | Look for |
| --- | --- | --- |
| Circuit breaker | [CircuitBreakers](../backend/main-service/src/main/java/com/cricket/ticketing/common/resilience/CircuitBreakers.java), [RedisBreakerConfig](../backend/main-service/src/main/java/com/cricket/ticketing/common/config/RedisBreakerConfig.java) ⭐ | built into the Redis template, so nobody can forget it |
| Retries | [RetryReadsFilter](../backend/api-gateway/src/main/java/com/cricket/gateway/RetryReadsFilter.java) | only GETs are repeated |
| Read replica | [FromReplica](../backend/main-service/src/main/java/com/cricket/ticketing/common/replica/FromReplica.java), [FromReplicaAspect](../backend/main-service/src/main/java/com/cricket/ticketing/common/replica/FromReplicaAspect.java), [ReplicaMonitor](../backend/main-service/src/main/java/com/cricket/ticketing/common/replica/ReplicaMonitor.java) | chosen by hand; not used when more than 5 s behind |
| Docker, CI/CD | [Dockerfile](../backend/Dockerfile), [ci.yml](../.github/workflows/ci.yml), [deploy.mjs](../backend/scripts/deploy.mjs) | build once, test that image, publish it; canary with rollback |
| Kubernetes | [main-service.yaml](../k8s/apps/main-service.yaml), [common-java.yaml](../k8s/apps/common-java.yaml), [network-policies.yaml](../k8s/apps/network-policies.yaml) | probes, limits, autoscaling 2 → 4 |
| Observability | [BookingMetrics](../backend/main-service/src/main/java/com/cricket/ticketing/booking/service/BookingMetrics.java), [observability.yaml](../backend/observability/src/main/resources/observability.yaml) | metrics and trace ids exist; dashboards don't yet |

**Theory:** concepts in [phase 10](notes/phase-10-resilience.md) (most useful), [phase 11](notes/phase-11-database-scaling.md), [phase 12](notes/phase-12-docker-cicd.md), [phase 13](notes/phase-13-kubernetes-monitoring.md). Skim 12 and 13 unless the role is DevOps.

**What still works** is a table worth learning: ["Each dependency stopped"](notes/phase-10-resilience.md#each-dependency-stopped).

---

## 7. Likely questions

Say the answers out loud. The code is the proof, so name the file.

| Question | Short answer |
| --- | --- |
| How do you prevent double booking? | Two guards. A Lua script in Redis holds all seats or none, atomically. At confirmation, a conditional `UPDATE` in Postgres takes only seats that are still free. Redis is fast, Postgres is right. |
| Why Redis if Postgres can do it? | So buyers don't wait on row locks while holding DB connections, and holds expire by themselves. In my small test it was **not** faster; the gain should appear under heavy contention, which I haven't load-tested yet. |
| Redis goes down during the sale? | Checkout answers 503 at once, browsing keeps working. I prefer no sale over a wrong one. |
| The user double-clicks Checkout? | Same `Idempotency-Key` → the first booking is returned. A unique constraint guarantees it. |
| The user pays after the hold expired? | The booking is rejected and refunded automatically. New payments also stop 2 minutes before the hold ends. |
| Is delivery exactly-once? | No: at-least-once, and consumers skip event ids they have already processed, in the same transaction as their own change. |
| Why so few microservices? | Booking and seats change in one transaction, so splitting them costs a distributed transaction for nothing. Auth and payment have clean boundaries. |
| How do you scale it? | Instances keep no important state, so add more. Then the database connections are the limit: hence the cache, replica and waiting room. Sharding by match would be next. |
| Where are you strict about consistency? | Strict where ownership or money changes (hold, confirm). Slightly old data is fine for display. |
| What was the hardest bug? | Redis hung, and timed-out holds still ran when it woke up. The open breaker refused the clean-up, so about 32 seats stayed blocked for 10 minutes. Fix: that clean-up bypasses the breaker (`RedisSeatHolds.undoHold`). |
| What would you improve? | Load test, dashboards and alerts, cancellation, and a synchronous replica so a disk failure can't lose confirmed bookings. |

**Numbers you can quote** (measured on one laptop; say so):

| What | Result |
| --- | --- |
| 50 users, 1 seat | 1 winner, 49 × 409 |
| 2,000 live viewers | update seen in 133 ms (p50), 242 ms (p99), 0 missed |
| Payment company slow, 60 users | half of the answers within 30 ms with breakers, 3.7 s without |
| One instance killed under load | 4,082 requests, 0 failed |
| 200 people, 300 seats | "just taken" errors: 72–97 without the waiting room, 11 with it |

**Be honest about:**
- **100K concurrent users is the design target, not a test result.** Say "designed for", never "handles".
- The payment company is a fake, on purpose: it can send webhooks twice, late or never.
- It ran on one laptop, never in a cloud.
- If asked how you built it: say that you used an AI assistant, and explain the decisions. That's why this reading matters.

---

## 8. Demo to show

Everything is in the [run guide](RUN_AND_BENCHMARK.md) (17 demos). These steps are the best five minutes of it.

### Before the interview (the evening before)

The first build takes several minutes, so never do it live.

1. Start **Docker Desktop** (about 8 GB memory). Stop the apps in IntelliJ.
2. In PowerShell:

   ```powershell
   cd "D:\Projects\ticket booking flash sale\backend"
   docker compose --profile app up -d --build --scale main-service=2
   docker compose --profile app ps
   ```

   Ready when there are 13 containers and both `main-service` ones are `healthy`.

3. Open http://localhost:8090 and log in: any phone number, code **`000000`**.
4. Go through the whole demo once. Record your screen as a backup.

**On the day:** the same command **without** `--build`, 10 minutes early.

### The demo (5 minutes)

| # | Do | They see | Say |
| --- | --- | --- | --- |
| 1 | Open the [demo match](http://localhost:8090/match/00000000-0000-0000-0000-00000000b001) in two windows, same block. In A: pick a seat, **Checkout** | The seat turns orange in B | "Only the change is pushed, over WebSocket, to all instances." |
| 2 | In A: **Pay**, then pay on the fake company's page ("webhook sent twice" is the best button) | Booking confirmed, once | "Webhook, outbox, RabbitMQ, confirmation. The second webhook changes nothing." |
| 3 | `& "C:\Program Files\Git\bin\bash.exe" scripts/race-demo.sh 50 500` | 1 × `201`, 49 × `409` | "50 users, one seat, two instances, one winner." |
| 4 | `docker kill ticketing-main-service-2`, then keep clicking | The page still works | "No important state in the instances; the gateway retries reads on the other one." |
| 5 | `docker compose stop redis`, try to check out, open the match list | Checkout refused at once, browsing works | "Consistency for bookings, availability for browsing." |

**Afterwards:** `docker compose start redis` and `docker start ticketing-main-service-2`.

**If they want more:** `node scripts/pay-demo.mjs` (payments going wrong, 1–2 min), `node scripts/crowd-demo.mjs` (waiting room and bot, 1 min), `node scripts/resilience-demo.mjs` (circuit breakers, 1.5 min).

### Show an open flash sale (optional)

The seeded sale only opens on 1 March 2027, so until then the match shows normal prices. This opens a 30% sale for 3 hours:

```powershell
$api = "http://localhost:8090/api/v1"; $match = "00000000-0000-0000-0000-00000000b001"; $json = "application/json"
Invoke-RestMethod "$api/auth/otp" -Method Post -ContentType $json -Body '{"phone":"+919000000001"}'
$admin = @{ Authorization = "Bearer " + (Invoke-RestMethod "$api/auth/login" -Method Post -ContentType $json -Body '{"phone":"+919000000001","code":"000000"}').accessToken }
$sale = @{ name = "Interview flash sale"; startsAt = [DateTime]::UtcNow.ToString("o"); durationMinutes = 180; discountPercent = 30 } | ConvertTo-Json
Invoke-RestMethod "$api/admin/matches/$match/sales" -Method Post -Headers $admin -ContentType $json -Body $sale
```

Reload the match after a minute (the pages are cached).

### If something goes wrong

| Problem | Fix |
| --- | --- |
| 502 everywhere | Still starting. Wait, then `docker compose --profile app ps` |
| Checkout says 422 | This user already has 6 seats for the match. Log in with another number |
| Race demo shows 50 × 409 | That seat is taken. Use another number, e.g. `501` |
| Docker won't start | Show the recording, `hold-seats.lua` and `ConcurrencyTest` |

**Stop:** `docker compose --profile app down`. Never add `-v`: it deletes the database.

---

## 9. What to skip

Not worth your time this week: `dto/` and `error/` packages, `components/ui/` (generated), `frontend/prototype/`, `infra/postgres/labs/`, the admin services (`LayoutService`, `MatchAdminService`), and how the demo scripts work inside.

**Where code and notes differ, trust the code.** Example: the phase 3 notes say the expiry job runs every 15 s; it now runs every 5 s.
