# Learning Plan & Progress Tracker

Cricket Match Ticket Booking & Flash Sale: a system design learning project.

**Stack:** Spring Boot · Next.js · PostgreSQL · Redis · Docker · Kubernetes

## How to use

- Work through the phases in order. Don't start the next topic until the current one is clear.
- Tick `[x]` once a task is done **and** understood.
- After each phase, fill in **Learnt** with 2–5 one-line takeaways (what it is, plus why we picked it).
- Status: `⬜ Not started` · `🟡 In progress` · `✅ Done`

## Overview

| # | Phase | Status |
| --- | --- | --- |
| 0 | Foundations | ⬜ |
| 1 | Main Service (Spring Boot basics) | ⬜ |
| 2 | Database Design | ⬜ |
| 3 | Seat Locking & Concurrency | ⬜ |
| 4 | Redis | ⬜ |
| 5 | Frontend: Listing & 2D Seat Map | ⬜ |
| 6 | Real-time Seat Updates | ⬜ |
| 7 | Microservices & API Gateway | ⬜ |
| 8 | Queues, Workers & Distributed Transactions | ⬜ |
| 9 | Rate Limiting & Virtual Waiting Room | ⬜ |
| 10 | Resilience Patterns | ⬜ |
| 11 | Database Scaling | ⬜ |
| 12 | Docker & CI/CD | ⬜ |
| 13 | Kubernetes, Monitoring & Logging | ⬜ |
| 14 | Load Testing & Tuning | ⬜ |

---

## Phase 0: Foundations ⬜

- [ ] Functional requirements (user, admin)
- [ ] Non-functional requirements (scale, latency, consistency)
- [ ] Capacity estimation (RPS, storage, bandwidth)
- [ ] High-level architecture diagram
- [ ] Core entities and API list (first draft)
- [ ] CAP theorem: where we need strong vs eventual consistency

**Learnt:**
- …

## Phase 1: Main Service (Spring Boot basics) ⬜

- [ ] Project setup (Maven/Gradle, folder structure)
- [ ] Spring internals: IoC container, bean lifecycle and scopes, proxies (why `@Transactional` needs them)
- [ ] Layered architecture: controller → service → repository
- [ ] DTOs vs entities, mapping
- [ ] REST API design: naming, status codes, pagination, versioning
- [ ] Global exception handling and a standard error format
- [ ] Validation
- [ ] OpenAPI / Swagger docs
- [ ] Unit tests and integration tests (Testcontainers)

**Learnt:**
- …

## Phase 2: Database Design ⬜

- [ ] Schema: stadium, stand, seat, match, sale, pricing, booking, payment, user
- [ ] Normalization vs denormalization trade-offs
- [ ] Indexes: B-tree, composite, covering; reading `EXPLAIN ANALYZE`
- [ ] Migrations with Flyway
- [ ] Transactions and isolation levels
- [ ] Seed data (stadium layout)
- [ ] SQL practice on our schema: JOINs, subqueries, `IN` vs `EXISTS`, `EXCEPT`/`UNION`, `GROUP BY` + `HAVING`, window functions

**Learnt:**
- …

## Phase 3: Seat Locking & Concurrency ⬜ (core)

- [ ] Reproduce the double-booking race condition
- [ ] Pessimistic locking (`SELECT ... FOR UPDATE`)
- [ ] Optimistic locking (`@Version`)
- [ ] Seat hold with TTL (temporary reservation)
- [ ] Hold expiry / release
- [ ] Idempotency keys for booking
- [ ] Compare the approaches under concurrent load

**Learnt:**
- …

## Phase 4: Redis ⬜

- [ ] Data structures and when to use each
- [ ] Caching patterns: cache-aside, write-through, write-behind
- [ ] Cache invalidation, TTL, cache stampede, hot keys
- [ ] Distributed lock (`SET NX PX`, Redisson) vs DB lock
- [ ] Seat holds in Redis
- [ ] Atomic operations with Lua scripts (inventory counters)
- [ ] Persistence (RDB/AOF) and eviction policies
- [ ] Hands-on: ZSET code (e.g. top-selling matches), Pub/Sub publisher + subscriber in Spring

**Learnt:**
- …

## Phase 5: Frontend: Listing & 2D Seat Map ⬜

- [ ] Next.js setup: App Router, rendering modes (CSR, SSR, SSG, ISR), Server vs Client Components, data caching
- [ ] Match listing page
- [ ] 2D stadium seat map: SVG vs Canvas (D-012)
- [ ] Seat hover: price, sale, metadata
- [ ] Select / deselect seats and a booking summary card
- [ ] State management and API data fetching
- [ ] Rendering performance for thousands of seats (Canvas, virtualization, zoom into a stand)
- [ ] nginx as a local CDN in front of the app (honours the Phase 4 `Cache-Control` headers; ETag)

**Learnt:**
- …

## Phase 6: Real-time Seat Updates ⬜

- [ ] Polling vs long polling vs SSE vs WebSocket
- [ ] Live seat status broadcast
- [ ] Scaling WebSockets across instances (Redis Pub/Sub)

**Learnt:**
- …

## Phase 7: Microservices & API Gateway ⬜

- [ ] Monolith vs microservices: when and why to split
- [ ] Service boundaries: auth, main (booking), payment, notification, admin
- [ ] API Gateway (Spring Cloud Gateway): routing, auth filter
- [ ] Auth: JWT, refresh tokens, OAuth2, passing identity between services
- [ ] Service discovery and centralized config
- [ ] Sync (REST/gRPC) vs async communication
- [ ] Database-per-service

**Learnt:**
- …

## Phase 8: Queues, Workers & Distributed Transactions ⬜

- [ ] Message brokers: Kafka vs RabbitMQ
- [ ] Delivery guarantees: at-most / at-least / exactly-once
- [ ] Workers: payment processing, notifications, hold expiry
- [ ] Saga pattern (choreography vs orchestration)
- [ ] Transactional Outbox
- [ ] Idempotent consumers, retries, dead-letter queues
- [ ] Payment gateway integration (test mode), moved from Phase 5 (D-025)
- [ ] Payment webhooks

**Learnt:**
- …

## Phase 9: Rate Limiting & Virtual Waiting Room ⬜

- [ ] Algorithms: fixed window, sliding window, token bucket, leaky bucket
- [ ] Distributed rate limiter with Redis
- [ ] Rate limiting at the gateway
- [ ] Virtual waiting room / queue-based admission for flash sales
- [ ] Bot protection basics

**Learnt:**
- …

## Phase 10: Resilience Patterns ⬜

- [ ] Timeouts and retries with backoff
- [ ] Circuit breaker (Resilience4j)
- [ ] Bulkhead, fallback
- [ ] Graceful degradation

**Learnt:**
- …

## Phase 11: Database Scaling ⬜

- [ ] Connection pooling (HikariCP)
- [ ] Read replicas and read/write splitting, replication lag
- [ ] Partitioning vs sharding, choosing a shard key
- [ ] Backups: full, incremental, PITR; restore drill
- [ ] Vertical vs horizontal scaling

**Learnt:**
- …

## Phase 12: Docker & CI/CD ⬜

- [ ] Dockerfiles (multi-stage builds)
- [ ] Docker Compose for the local environment
- [ ] CI pipeline: build, test, lint, image push (GitHub Actions)
- [ ] CD: deployment strategies (rolling, blue-green, canary)
- [ ] Secrets management

**Learnt:**
- …

## Phase 13: Kubernetes, Monitoring & Logging ⬜

- [ ] K8s basics: Pod, Deployment, Service, Ingress, ConfigMap, Secret
- [ ] Health probes, resource limits
- [ ] Autoscaling (HPA)
- [ ] Metrics: Prometheus + Grafana
- [ ] Centralized logging: Loki / ELK
- [ ] Distributed tracing: OpenTelemetry
- [ ] Alerting

**Learnt:**
- …

## Phase 14: Load Testing & Tuning ⬜

- [ ] Load test the flash sale (k6 / Gatling)
- [ ] Find bottlenecks: DB, cache, threads, network
- [ ] Tune, retest, record before/after numbers
- [ ] Final architecture review

**Learnt:**
- …

---

## Related docs

- [DECISIONS.md](DECISIONS.md): decision log (what we chose, and why)
- [requirements.md](requirements.md): final requirements spec
- [notes/](notes/): revision notes for each phase (full explanations)
