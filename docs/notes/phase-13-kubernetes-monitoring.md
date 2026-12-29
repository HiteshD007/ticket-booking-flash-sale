# Phase 13: Kubernetes, Monitoring & Logging (plan + build log + concepts)

## Proposed plan (approved 2026-12-29)

**Already there:** health checks, graceful shutdown, secrets as files and published images.

**What's missing:**
- **Self-healing and scaling:** Compose doesn't add instances under load, and there is only one gateway and one auth-service.
- **Visibility:** when something is slow, you search each container's log by hand. Nobody is told when a message lands in a dead-letter queue.

### What I'll build

| # | Where | Change |
| --- | --- | --- |
| 1 | all Java services | **Metrics**, including our own: checkouts by result, waiting outbox events, breaker state. |
| 2 | all Java services, `messaging` | **One trace id per request**, in every log line and across RabbitMQ. The outbox must store it (a new column), or the trace ends there. |
| 3 | `k8s/` | **The apps in Kubernetes:** Deployments, Services, Ingress, ConfigMaps and Secrets. Two gateways and two auth-services. |
| 4 | the same | **Probes, memory and CPU limits, and network rules** that let only the gateway reach the public-facing services (D-030). |
| 5 | the same | **Autoscaling main-service from 2 to 4.** Its connection pool shrinks: 4 × 20 plus the other services is more than Postgres's default of 100. |
| 6 | `k8s/monitoring/` | **Prometheus, Grafana, Loki and Tempo**, with one dashboard: traffic, errors, latency, sales. |
| 7 | the same | **Alerts:** many errors, slow checkout, dead-letter messages, stuck outbox, replica lag, open breaker. |
| 8 | scripts, CI, docs | **Start script and demos:** kill a pod, scale under load, roll out a broken version, follow one booking through all services. CI checks the Kubernetes files. |

### Decisions to approve

- **D-061: k3d for the local cluster.** It's light and includes an ingress, CPU metrics and network rules. kind and Docker Desktop's cluster need more add-ons.
- **D-062: Postgres, Redis, RabbitMQ and nginx stay in Compose, outside the cluster.** They play the managed database and CDN you'd rent in production, and the replica and backups keep working. The cost is less practice with databases in Kubernetes.
- **D-063: Kustomize, not Helm.** It's built into `kubectl` and keeps the files plain YAML. Helm suits packages that others install.
- **D-064: Loki, not ELK.** Elasticsearch needs too much memory here. Loki indexes only labels, so searching text is slower.
- **D-065: OpenTelemetry for traces, stored in Tempo.** It's the vendor-neutral standard, and Grafana can jump from a log line to its trace.
- **D-066: Alerts through Prometheus and Alertmanager**, shown in their web pages. Nothing is sent to email or chat.

**Not included:** a cloud cluster, HTTPS, a service mesh, GitOps, and an automatic canary. Kubernetes stops a rollout if new pods aren't ready, but doesn't compare error rates like `deploy.mjs` does, so I'll keep that script for Compose.

**Main risk:** memory. The laptop has 16 GB, and Docker usually gets about half. If it's too tight, I'll run single instances and make Tempo optional.

**Order:** 1 → 8, with a push after steps 2, 5 and 8.

---

## Build log

| Built | Where | Why this way |
| --- | --- | --- |
| Shared setup for metrics and traces | `backend/observability` | A small library plus one `observability.yaml` that every service imports. Otherwise five copies would drift apart. Plumbing only, like `messaging` (D-042). |
| Our own metrics | `BookingMetrics`, `OutboxMetrics`, `ReplicaMetrics`, `CircuitBreakers`, `GatewayCalls` | Checkouts by result, seats sold, revenue, waiting events and their age, open breakers, usable replica. |
| Trace across RabbitMQ | `outbox.traceparent`, `Outbox`, `OutboxRelay` | The relay is a job and publishes later, so the trace has to be saved with the event. |
| Less noise | `ObservabilityAutoConfiguration`, `observability.yaml` | Without filters, 36 of 50 traces were single Redis commands from jobs. Health checks would also hide errors in the error rate. |

**Checked in the full Compose stack:** one trace runs webhook → gateway → payment → main → notification. Paying gives several traces, because the payment company's webhook starts a new one; the booking id connects them.

**Limits:** SQL statements aren't in the traces (needs one more library).

## Concepts

### The three signals

**What:** metrics = numbers over time ("is something wrong?"), traces = one request's path ("where?"), logs = details ("why?").
**Where:** `/actuator/prometheus`; `traceId` in every log line.
**Interview:** start from the alert (metric), open a slow trace, read its logs. What to measure for a service: rate, errors, duration (RED).

### Counter, gauge, histogram

**What:** a counter only goes up; a gauge goes up and down; a histogram counts requests per duration bucket.
**Where:** `booking.checkouts`; `outbox.oldest.age`; `http.server.requests` with the buckets in `observability.yaml`.
**Interview:** why not the average latency? It hides the slow 1%. Why buckets and not a ready-made p99? Buckets from several instances can be added up, percentiles can't.

### Cardinality

**What:** every combination of tag values is its own time series.
**Where:** `BookingMetrics`: the result code is a tag, the match or user id is not.
**Interview:** a user id as a tag means millions of series, and Prometheus runs out of memory. Ids belong in logs and traces.

### Pull or push

**What:** Prometheus fetches metrics from the services; other systems have the services send them.
**Interview:** pull notices a dead service by itself. Push suits short jobs that end before anyone asks.

### Distributed tracing and context propagation

**What:** a trace is a tree of spans (steps). Each call passes on the trace id and its own span id, in the `traceparent` header.
**Where:** HTTP calls: automatic, once the client knows the observation registry (`PaymentClient`). RabbitMQ: a message header. The outbox: a column.
**Interview:** where do traces break? Wherever work changes thread, process or time without the header: queues, outbox, jobs.

### Sampling

**What:** keeping only some traces.
**Where:** 100% here.
**Interview:** head sampling decides at the start: cheap, but misses rare errors. Tail sampling decides at the end and can keep all slow and failed ones, but must hold every trace until then.

## ⏸ Resume here

Steps 1 and 2 are built, all 176 backend tests pass. Waiting for the user's review and push. PLAN.md items: none complete yet.
**Pending from Phase 12:** first deployment of published images (demo 17); GitHub ruleset (CI required for `main`); should Dependabot ignore new major Java versions?
**Next:** step 3 (`k8s/`), which starts with installing k3d (approved).
