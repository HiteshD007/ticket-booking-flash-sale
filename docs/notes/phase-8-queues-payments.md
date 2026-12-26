# Phase 8: Queues, Workers & Payments (build log + concepts)

> Build-first mode. **Concepts** = study list for after the project and for interviews:
> what it is · where it's used here · interview angles.

## Build log

### Part 1: messaging ✅ (2026-12-24)

- **RabbitMQ** in Compose (5672, web UI on http://localhost:15672, `ticketing` / `secret`).
- **Messaging code** (now in `backend/messaging`): outbox, relay, consumer wrapper (skip repeats, retry, dead letters). Migration V4.
- An event that can't be sent waits longer each time (1 s up to 5 min), so it can't block the others.
- RabbitMQ isn't part of the health check: with it down, checkout still works.

**Checked** in Docker: 250 events written before RabbitMQ existed and 5 written while it was stopped: all 255 arrived.

### Part 2: payments ✅ (2026-12-24)

- **`messaging`** is now a shared library (D-042).
- **payment-service** (8082, database `payment`): starts payments, receives webhooks, refunds, reconciliation job.
- **main-service:** `POST /bookings/{id}/payments`; takes the payment or publishes `booking.rejected` with a reason: `EXPIRED`, `SEATS_LOST`, `ALREADY_PAID`, `WRONG_AMOUNT`, `UNKNOWN_BOOKING`. V5 drops its unused `payments` table and adds `bookings.payment_id`.
- **Fake gateway** (`infra/fake-gateway`, port 9100): a pay page whose buttons also send the webhook twice, late or never.
- main-service compares the paid amount with **its own** price, so a wrong amount anywhere on the way can't confirm a booking.
- Two clicks or two tabs get the **same** open payment, so paying twice is prevented first and refunded only as a fallback.

**Checked** in Docker (`scripts/pay-demo.mjs`):

| Case | Result |
| --- | --- |
| normal, or webhook sent twice | confirmed after 0.3 s, once |
| card declined, then a second try | confirmed |
| webhook 20 s late | confirmed after 20.5 s |
| webhook never sent | confirmed after 61.5 s (the job asks after 1 min) |
| seats released, then paid | refunded after 2 s |
| RabbitMQ down for 15 s | confirmed after 19.8 s; the refund case after 23.4 s |
| main-service down after paying | confirmed once it was back |
| payment-service down | 503 at once, seats stay held |

### Part 3: notifications and frontend ✅ (2026-12-24)

- **notification-service** (8083): writes the ticket and refund messages to its log. A real SMS would also need the phone number, which only auth-service knows.
- **Booking page:** real Pay button, and states for checking, confirming, declined and refunded. It asks payment-service directly (`GET /payments?bookingId=`), so main-service keeps no copy of payment states.
- The countdown now ends when paying stops (8 min), not when the hold ends (10 min); the server sends `payBy`.
- The dev-only pay endpoint is deleted.

**Checked** in Docker: notification-service stopped while three users paid: every message arrived later, exactly once. Browser tests cover decline and retry, and a refund.

## Plan (approved 2026-12-24, D-034 to D-043)

1. **Messaging:** outbox, relay, duplicate check, retries, dead letters.
2. **Payments:** payment-service, fake gateway, signed webhooks, confirm and refund, reconciliation job.
3. **Notifications and frontend:** ticket message, real Pay button, "confirming" and "refunded" states; delete the dev-only pay endpoint.
4. **Razorpay:** optional, needs the user's test keys. Added **next to** the fake gateway, never instead of it (D-043).

## Questions I asked

### Does RabbitMQ take a batch of events from Postgres and process them?

**Short answer:** no. Our **relay** takes the batch; RabbitMQ only stores and delivers; the **consumer** does the work.

1. **Service:** one transaction saves the business change and an `outbox` row (`sent = false`).
2. **Relay** (a small job in the same service): reads a batch of unsent rows, publishes each to RabbitMQ, marks it sent once RabbitMQ confirms.
3. **RabbitMQ:** keeps each message in a queue until a consumer acknowledges it. It never touches Postgres.
4. **Consumer** (another service): handles the message, updates **its own** database, then acknowledges.

- "Sent" means "RabbitMQ has it", not "the work is done".
- Crash between publishing and marking sent → the event is sent again. So consumers remember event ids and skip repeats.

### What is a choreographed saga?

**Short answer:** a chain of local transactions in different services. Each service reacts to an event and publishes the next one; nobody is in charge.

- **Why:** payment-service and main-service have separate databases, so one transaction can't cover both. A failed step is undone by a **compensating action** (here: a refund), not a rollback.

| Step | Service | Hears | Own transaction | Publishes |
| --- | --- | --- | --- | --- |
| 1 | payment | gateway webhook | payment → CAPTURED | `payment.captured` |
| 2a | main | `payment.captured` | booking → CONFIRMED, seats → BOOKED | `booking.confirmed` |
| 2b | main | `payment.captured`, but the hold expired | booking → EXPIRED | `booking.rejected` |
| 3a | notification | `booking.confirmed` | ticket message sent | – |
| 3b | payment | `booking.rejected` | payment → REFUND_PENDING, then refund | – |

| | Choreography | Orchestration |
| --- | --- | --- |
| Control | each service knows its own reaction | one coordinator tells each service what to do |
| Good | loose coupling, nothing extra to run | the whole flow and its state are in one place |
| Bad | the flow is spread out, harder to follow | the coordinator must know every step |
| Use for | a few steps | long or branching flows |

**Interview:** a saga has no isolation: others can see "paid, not yet confirmed", so the UI needs a "confirming" state. Compensation can fail too, so it must be retried and safe to repeat.

### The webhook was sent twice. Where do I see that, and why did nothing happen twice?

**Short answer:** the fake gateway's log shows both; the payment's status makes the second one do nothing.

| Step | Count | See it in |
| --- | --- | --- |
| webhooks sent, both answered 200 | 2 | `docker compose --profile app logs fake-gateway` |
| payment captured | 1 | `logs payment-service` |
| `payment.captured` event | 1 | `outbox` table, database `payment` |
| ticket message | 1 | `logs notification-service` |

- Both lock the same payment row. The first changes `CREATED` → `CAPTURED` and saves the event. The second waits, sees `CAPTURED`, and stops (`PaymentEntity.capture()`).
- It still gets a 200: after an error the gateway would send it again.

**Interview:** checking the status **without** the lock would be a race: both could read `CREATED` and publish two events.

## Concepts

### Message broker: RabbitMQ vs Kafka

**What:** RabbitMQ = queues; a message is gone once acknowledged. Kafka = a log; messages stay and each consumer remembers its position.
**Where:** `EventQueues` (one topic exchange, one queue per consumer), `backend/compose.yaml` (D-034).
**Interview:** RabbitMQ for tasks (routing, per-message retry). Kafka for event streams (replay, very high volume, order within a partition).

### Transactional outbox

**What:** solves the *dual write*: a database and a broker can't commit together, so the event is first saved as a row.
**Where:** `Outbox` (needs a transaction), `OutboxRelay`, table `outbox`.
**Interview:** polling vs change data capture (Debezium). Several relays: `FOR UPDATE SKIP LOCKED`. It guarantees at-least-once, not exactly-once.

### Publisher confirms and returns

**What:** RabbitMQ tells the sender "stored" (confirm) or "no queue wants this" (return).
**Where:** `EventSender`. The relay marks a row sent only after the confirm.
**Interview:** a message that matches no queue is confirmed **and dropped**, so confirms alone aren't enough.

### Delivery guarantees and idempotent consumers

**What:** at-most-once can lose, at-least-once can repeat. "Exactly-once" in practice = at-least-once + skipping repeats.
**Where:** `EventConsumer`: the `processed_events` row and the handler's changes share one transaction.
**Interview:** acknowledge **after** the commit. Effects outside the database (SMS, refund) need their own idempotency key.

### Retry queue and dead-letter queue

**What:** a failed message waits in a queue with a time limit, then goes back. After too many tries it's parked for a person.
**Where:** `<queue>.retry` and `<queue>.dead`; the try count comes from RabbitMQ's `x-death` header.
**Interview:** poison message = always fails; without a limit it loops forever. An unreadable one skips the retries. A dead-letter queue needs an alert (Phase 13).

### Quorum queue

**What:** a replicated queue (Raft: a majority must have the message).
**Where:** all our queues. One node in dev, so no real replication yet.
**Interview:** vs classic queues: safer, a bit slower. Survives losing a minority of nodes.

### Webhook

**What:** the gateway calls us when something happened. The only proof of payment: the browser may be closed, or lying.
**Where:** `PaymentController.webhook`, `FakeGateway.readWebhook`.
**Interview:** check the HMAC signature over the **raw** body, with a constant-time compare. Save, answer 200 fast, do the work later. Expect repeats, wrong order, and none at all.

### Idempotency through a state machine

**What:** each step is allowed only from certain states, checked under a row lock, so a repeat changes nothing.
**Where:** `PaymentEntity`; no table of webhook ids needed.
**Interview:** three tools here: unique key (checkout), stored event ids (queue), state machine (webhooks).

### Reconciliation

**What:** a job that asks the other side about everything unfinished. Webhooks for speed, asking for correctness.
**Where:** `PaymentCheckJob`, `PaymentStore.claimDue` (claims rows by moving `next_check_at`, so no lock is held during the network call).
**Interview:** the same idea as the 30 s seat reload (D-027). Refunds run here too, so they retry for as long as needed.

### Never call the network inside a transaction

**What:** a slow answer would hold a DB connection and row locks; ten of those and the pool is empty.
**Where:** `PaymentStore` (transactions) vs `PaymentService` (gateway calls).
**Interview:** save first, call, save the result. A crash in between is safe because the call can be repeated with the same id.

### Shared library in microservices

**What:** common code as a dependency (npm package = Maven artifact).
**Where:** `backend/messaging`, switched on by Spring Boot auto-configuration (D-042).
**Interview:** fine for plumbing, risky for business classes: every change then needs all services released together ("distributed monolith").

### Event-carried state

**What:** the event contains everything the listener needs, so it never calls back.
**Where:** `booking.confirmed` carries the teams, venue, time and seats for the ticket.
**Interview:** vs a thin event (only an id): bigger messages and possibly old data, but the listener works while the other service is down.

### Eventual consistency in the UI

**What:** paid, but not confirmed yet. The page must say so instead of guessing.
**Where:** `lib/payment-state.ts` ("checking", "confirming", "refund on its way").
**Interview:** the return from the pay page proves nothing (the user may not have paid), so the page only looks for a result. Frontend combining two services = API composition.
