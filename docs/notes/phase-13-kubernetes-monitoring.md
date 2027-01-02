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
| The apps in Kubernetes | `k8s/apps` | One file per service with only its differences; `common-all.yaml` and `common-java.yaml` hold the rest. |
| What stays outside | `backend/compose.k8s.yaml`, `k8s/apps/outside.yaml` | Same databases and secrets as the Compose deployment, but its own data. The apps find them under the same names as before. |
| Start script | `backend/scripts/k8s.mjs` | Databases, cluster, secrets, apps, nginx, in the right order. The same command updates or rolls back. |
| nginx for both worlds | `infra/nginx/upstreams.*.conf` | Only the target differs, so there's one `nginx.conf`. |
| Visitor addresses | `rate-limit.trusted-proxies` | The ingress is a second proxy. Without this, all visitors would share one rate limit. |

**Checked in the full Compose stack:** one trace runs webhook → gateway → payment → main → notification. Paying gives several traces, because the payment company's webhook starts a new one; the booking id connects them.

**Checked in Kubernetes** (12 users who browse, book and release):

| Test | Result |
| --- | --- |
| Killed one main-service and one api-gateway pod | 0 failed requests; Kubernetes started new ones |
| Replaced every service, four times | 21,591 requests, 0 failed |
| About 490 requests/s against main-service | 2 → 3 pods after 40 s, 4 after 90 s; back to 2 about 2.5 minutes after the load ended |
| Calls the network rules forbid (e.g. frontend → main-service) | blocked |
| Memory for everything, with 4 main-service pods | about 4.5 GB of Docker's 7.6 GB |

**Limits:**
- SQL statements aren't in the traces (needs one more library).
- A deployment also triggers the autoscaler, because Java uses a lot of CPU while starting. It scales back by itself.
- One node: if it fails, everything in the cluster is down.
- The databases must run before the apps start. `k8s.mjs` takes care of that.

## Side step: admin pages (approved and built 2027-01-02)

Not part of Phase 13; asked for before the interviews.

### Plan as approved

| | Create | View | Edit | Remove |
| --- | --- | --- | --- | --- |
| **Stadiums** | Name, location, stands, blocks, rows and seats | List and seat map preview | Name and location any time; layout only until its first match | Only if it has no matches |
| **Matches** | Stadium, teams, time, prices | List, seats sold, revenue | Prices any time; teams and time until the first booking | Delete if never booked, otherwise **cancel** |
| **Flash sales** | Whole stadium or chosen blocks | Upcoming, open and ended | Name, discount, times, blocks | Delete; an open sale ends at once |
| **Waiting room** | Turn on | Current settings | Opening time, number of shoppers | Turn off |
| **Refund policy** | Set tiers | Current tiers | Replace tiers | – |

Customers: a `/matches` page with every upcoming match by day, search and an "On sale now" filter. Matches at the same time are shown equally on the home page. Cancelled matches leave the lists.

Rules: D-067 (cancel = 100% refund, in the background), D-068 (booked matches are never deleted), D-069 (4 hours between matches in one stadium). Sale and price edits never change existing bookings.

**Not included:** managing users, picking single seats for a sale, a message to customers about the cancellation itself (they do get the refund message), customers cancelling their own bookings (F11).

### Built, and why this way

- **Cancel** only sets the match's status. `BookingExpiryJob` then asks the database for live bookings of cancelled matches, 100 at a time. So a crash, or a checkout that finishes just after the cancellation, needs no special handling.
- **The refund reuses `booking.rejected`** (reason `MATCH_CANCELLED`): payment-service needed no change.
- **Edit and delete lock the match row with `FOR UPDATE`.** A new booking's foreign key check waits for that lock. Hibernate's `PESSIMISTIC_WRITE` isn't enough: on Postgres it becomes `FOR NO KEY UPDATE`, which lets the foreign key check through.
- **`MatchBookings` interface** in the match module, implemented by booking: match must ask "is it booked?", but the dependency still points booking → match.
- **Admin pages read uncached `/admin/**` endpoints.** The public ones are cached for 60 s, so a saved change would seem lost.

## Concepts

### Dependency inversion between modules

**What:** the module that needs an answer defines the interface; the module that knows the answer implements it. So the dependency doesn't turn around.
**Here:** `match/service/MatchBookings.java`, implemented by `booking/service/MatchBookingsLookup.java`.
**Interview angles:** how do you avoid circular dependencies between modules? What would this become if booking were its own service? (An HTTP call, or a local copy kept up to date by events.)

### Row lock modes in Postgres

**What:** a foreign key check takes `FOR KEY SHARE` on the parent row. Only `FOR UPDATE` blocks it; `FOR NO KEY UPDATE` doesn't.
**Here:** `MatchRepository.lock`, tested in `MatchCancellationTest.deleteWaitsForARunningCheckout`.
**Interview angles:** how do you stop a booking from slipping in between "never booked" and the delete? Why not just rely on the foreign key? (It does protect the data, but the admin would get an unclear error.)

### Level-triggered background work

**What:** the job asks "what still needs doing?" each run, instead of reacting once to an event that can be lost.
**Here:** `BookingRepository.lockLiveOfCancelledMatches`. Kubernetes controllers work the same way.
**Interview angles:** what happens if the server dies halfway through 10,000 refunds? Why batches? Why `SKIP LOCKED`?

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

### Pod, Deployment, Service, Ingress

**What:** Pod = one running instance. Deployment = "keep N pods of this version running" and replaces them step by step. Service = one stable name and address for pods that come and go. Ingress = the door from outside, routing by path.
**Where:** `k8s/apps/main-service.yaml`, `ingress.yaml`.
**Interview:** you describe the wanted state, and controllers keep working towards it. That's why a killed pod comes back without anyone doing anything.

### ConfigMap and Secret

**What:** settings and passwords outside the image, as variables or files.
**Where:** `kustomization.yaml` (the name contains a hash, so a changed setting replaces the pods); Secrets come from `k8s.mjs`.
**Interview:** is a Secret encrypted? No, only base64. Access rights and encryption at rest protect it; many teams use an external secret manager.

### Startup, readiness and liveness probes

**What:** startup: still starting, leave it alone. Readiness: may it get requests? Liveness: is it stuck, restart it?
**Where:** `common-java.yaml`.
**Interview:** why not check the database in them? With the database down, all pods would be taken out or restarted at once, and that repairs nothing.

### Requests and limits

**What:** request = reserved for the pod, used to choose a node. Limit = the maximum.
**Where:** `resources` in each file; `-Xmx` in `kustomization.yaml`.
**Interview:** over the CPU limit a pod is slowed down, over the memory limit it's killed (OOMKilled). Java needs memory besides the heap, so the heap must be clearly smaller than the limit.

### Autoscaling (HPA)

**What:** pods = current pods × current CPU ÷ target CPU, checked every 15 s.
**Where:** `main-service.yaml`, 2 to 4 pods at 70% of the *requested* CPU.
**Interview:** what limits scaling? Here the database connections: 4 pods × pool size must fit. And it reacts after the load arrives, so for a sale with a known start you scale up beforehand.

### Network policies

**What:** firewall rules between pods, by label. Without any, every pod reaches every other.
**Where:** `network-policies.yaml`: closed by default, then one rule per service.
**Interview:** they need a network plugin that enforces them; with some, the rules exist but do nothing. So test that a forbidden call really fails.

### Pod termination

**What:** Kubernetes sends SIGTERM and removes the pod from the Service *at the same time*, so requests still arrive for a moment.
**Where:** `preStop: sleep 5`; main-service drains by itself (`DrainBeforeShutdown`).
**Interview:** same gap as in Phase 12 with Docker. Fix: keep answering for a few seconds, then stop.

## ⏸ Resume here

**Admin side step:** built on `admin-ui`; the user opens the pull request and merges it. Open: CI on that PR is the first full-stack run of all browser tests, including "a paid ticket for a cancelled match is refunded" and the booking tests that now start from `/matches`. If one fails, fix that first.

Steps 1 to 5 are built, tested and pushed (`afadb14`). PLAN.md items the user may tick: K8s basics, health probes and resource limits, autoscaling.
**Not tried yet:** `k8s.mjs up <commit id>` with published images. Try it with `afadb14` (full commit id) once CI has published its images.
**Pending from Phase 12:** first deployment of published images (demo 17); GitHub ruleset (CI required for `main`).
**Next:** step 6 (`k8s/monitoring/`: Prometheus, Grafana, Loki, Tempo). Prometheus needs its own network rule to reach the services.
