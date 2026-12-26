# Cricket Ticket Booking & Flash Sale

[![CI](https://github.com/HiteshD007/ticket-booking-flash-sale/actions/workflows/ci.yml/badge.svg)](https://github.com/HiteshD007/ticket-booking-flash-sale/actions/workflows/ci.yml)

Thousands of people want the same seats in the same second. This project sells each seat exactly once, stays fast, and keeps working when parts of it fail. Built to learn system design.

**Stack:** Java 25, Spring Boot 4, Next.js 16, PostgreSQL 18, Redis 8, RabbitMQ 4, nginx, Docker, GitHub Actions

```text
browser → nginx (cache) → API gateway → auth-service
             │            (rate limits)  main-service (2×) → Redis: seat holds, waiting room
             └→ Next.js                       │            → Postgres + read replica
                                         RabbitMQ
                                              │
                            payment-service ──┴── notification-service
```

## What it shows

- **No double booking:** seats are held atomically in Redis; Postgres has the final say.
- **Flash sales:** a virtual waiting room, rate limits, and live seat updates over WebSocket.
- **Payments across services:** saga with a transactional outbox, idempotent consumers and automatic refunds.
- **Failures:** circuit breakers, bulkheads and retries; browsing survives an outage of Redis, RabbitMQ or the replica.
- **Data:** read replica with lag detection, point-in-time restore.
- **Delivery:** images are built once, tested in a browser, then deployed with a canary and automatic rollback.

## Try it

Needs Docker, with about 8 GB of memory.

```bash
cd backend
docker compose --profile app up -d --build --scale main-service=2
```

Open http://localhost:8090. Any phone number works; the login code is `000000`. Payments go to a fake payment company.

## Read more

- [Run guide](docs/RUN_AND_BENCHMARK.md): demos with expected results, from "50 users race for one seat" to "deploy a broken version"
- [Decisions](docs/DECISIONS.md): what was chosen, and why
- [Notes per phase](docs/notes/): plan, build log, measurements, concepts
