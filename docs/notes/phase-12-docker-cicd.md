# Phase 12: Docker & CI/CD (plan + build log + concepts)

## Proposed plan (approved 2026-12-26)

**Already there:** multi-stage, non-root Dockerfiles for every app, the whole system in Docker Compose, 170 backend tests, 25 frontend unit tests and 7 browser tests.

**What's missing:**
- **Automation:** tests and image builds happen only when you run them. Nothing stops a broken commit from landing on `main`.
- **Deployment:** images exist only on this laptop. An update means restarting containers, with no way back if the new version is broken.
- **Secrets:** every password is `secret`, and the repo is public. auth-service also creates a new signing key at each start, so its restart makes all access tokens invalid.

### What I'll build

| # | Where | Change |
| --- | --- | --- |
| 1 | `backend/Dockerfile` | **One Dockerfile for all 5 Java services**, with the service name as an argument. Today there are 5 near-copies. |
| 2 | `.github/workflows/ci.yml` | **On every pull request and push to `main`:** backend tests, frontend type check, lint, unit tests and build, plus checks of shell scripts, workflows and leaked secrets. |
| 3 | the same workflow | **Browser tests against the full Compose stack**, using the images built in that run. |
| 4 | the same workflow, `main` only | **Push those same images to GitHub's registry (GHCR)**, tagged with the commit id. They are scanned for known vulnerabilities first. |
| 5 | `compose.deploy.yaml` | **A production-like stack** that runs the registry's images, with its own project name and volumes, so your dev data stays untouched. No fixed login code. |
| 6 | the same file, a setup script | **Real secrets:** random passwords and a permanent signing key, in files that git ignores. Containers get them as mounted files. Local development keeps its simple passwords. |
| 7 | `scripts/deploy.mjs` | **Rolling update of main-service with a canary step:** start one new instance, give it part of the traffic, check it, then replace the rest. If it fails, the old version stays. |
| 8 | demo and docs | Deploy under load and aim for 0 failed requests, then deploy a broken version and watch it roll back. Also a `README.md` with the CI status, and automatic dependency updates (Dependabot). |

### Decisions to approve

- **D-055: GitHub Actions and GHCR.** They're free for public repos and need no extra account or stored password. Jenkins would need its own server, and Docker Hub a token.
- **D-056: Build once, then test and publish the same image**, tagged with the commit id. Rebuilding for the release could ship something that was never tested. `latest` doesn't tell you what's running and can't be rolled back to.
- **D-057: CI publishes, but you start the deployment on your laptop.** We have no server, and letting GitHub run jobs on your laptop is unsafe for a public repo, because a stranger's pull request could run code there.
- **D-058: Rolling update with a canary step.** Blue-green needs a second copy of everything, which is too much for this laptop. It will be explained in the notes.
- **D-059: Secrets as files, not environment variables.** Variables show up in `docker inspect` and often in logs. A secret manager such as Vault is the production choice, but one more system to run.
- **D-060: Biome for frontend linting, no Java formatter.** Biome is one fast tool, where ESLint needs several plugins. A Java formatter would rewrite almost every file for little gain.

**Not included:** Kubernetes (Phase 13), a cloud server, a domain or HTTPS, and signed images.

### What I need from you

- **Pushes:** a workflow runs only on GitHub. I'll stage the files and give you commit messages as before, and I can read the results of public runs. Expect a few small fix commits.
- **Two clicks in GitHub, once:** make the published packages public, and require CI to pass before merging to `main`. I'll give you the exact steps.

**Order:** 1 → 2 → 3 → 4 → 5 → 6 → 7 → 8, with a push after steps 3, 4 and 8. Then the notes (this plan first, word for word), the decisions, the run guide and both `CONTEXT.md` files.

---

## Build log

| Built | Where | Why this way |
| --- | --- | --- |
| One Dockerfile for 5 services | `backend/Dockerfile` | The build stage doesn't know which service it's for, so it runs once for all five images. |
| CI | `.github/workflows/ci.yml` | Three quick jobs in parallel (checks, backend, frontend), then one job that builds, scans, tests in a browser and publishes. One job, so the tested images never leave the machine. |
| Pinned tools | the same file | Actions by commit, tools by digest: a tag can be moved to malicious code later. |
| Production-like stack | `backend/compose.deploy.yaml` | Only the differences from `compose.yaml`, so the two can't drift apart. |
| Secrets | `scripts/secrets.mjs` | Random, never overwritten. Spring reads the mounted files as properties (`configtree:`). |
| Deployment | `scripts/deploy.mjs` | Every service: start new, wait until healthy, stop old. main-service's first new instance is a canary. |
| Draining | `DrainBeforeShutdown` | Before stopping, main-service answers for 5 more seconds and asks the gateway to close its connections. |
| Dependabot | `.github/dependabot.yml` | Monthly and grouped. CI tests each update. |

**Changed from the plan:** all services are replaced without a pause, not only main-service. The first try recreated the others, and users got 502 while the gateway restarted.

### Problems found by deploying under load

| Seen | Cause | Fix |
| --- | --- | --- |
| 111 × 502 during a good deployment | the gateway and other single instances were stopped before the new one ran | start new before stopping old, for every service |
| The canary "passed" with 9 requests, while the version couldn't reach Redis | the gateway kept using its open connections to the old instances | connections live at most 5 s (`max-life-time`) |
| The same canary: slow pages counted as fine | it only looked for errors | a simple page must answer within 3 s |
| 66 × 502, but only in some runs | nginx tried the new gateway before its port was open, then avoided it for 10 s. Meanwhile the old one stopped | `max_fails=0` in `nginx.conf` |
| Critical and high vulnerabilities in our images | the base images were older than the fixes; npm brought its own | `apk upgrade`, and no npm in the frontend image: 0 critical, 0 high with a fix available |

**Lesson:** one run with 0 failures proved little; the 502s came back in the next one. After the last fix, the good deployment ran four times in a row: 13,964 requests, 0 failed.

**Limits:**
- A broken version costs a few failed checkouts, because the canary gets real traffic.
- Only main-service gets a canary check. If another service fails, it's rolled back, but main-service already has the new version; the script prints the command to undo it.
- Postgres, Redis, RabbitMQ and nginx are not updated by the script.

## Concepts

### CI and CD

**What:** continuous integration tests every change automatically. Continuous delivery: every version that passed *can* be deployed. Continuous deployment: it *is* deployed, without a person.
**Where:** `ci.yml`; delivery, because you start `deploy.mjs` yourself (D-057).
**Interview:** what belongs in the pipeline, and in what order? Fast checks first, slow browser tests last.

### Build once, deploy many

**What:** one image goes through every step; only configuration and secrets differ per environment.
**Where:** the `images` job; tag = commit id (D-056).
**Interview:** a rebuild can pick up a newer dependency, so you'd ship something untested. Why not `latest`? You can't tell what's running, and can't go back.

### Multi-stage builds and layers

**What:** build tools stay in the first stage. Each instruction is a cached layer; a change rebuilds everything after it.
**Where:** both Dockerfiles; Spring's jar is split so that libraries and our code are separate layers.
**Interview:** put what changes least first. Smaller images start faster and have less to attack.

### Rolling, blue-green, canary, recreate

| Strategy | How | Good | Bad |
| --- | --- | --- | --- |
| Recreate | stop old, start new | simple; versions never mix | downtime |
| **Rolling** (here) | replace one instance at a time | little extra capacity | versions mix; rolling back takes as long as the update |
| Blue-green | full second copy, switch all traffic at once | instant way back | twice the servers; a bug hits everyone at once |
| **Canary** (first step here) | a small share of traffic goes to the new version first | a bug hits few users | needs good metrics and enough traffic |

**Interview:** the database is shared in all of them, so none of them undoes a migration. Feature flags separate "deployed" from "switched on".

### Expand and contract

**What:** change the database in steps that both the old and the new version can live with. Renaming a column: add the new one → write both and copy old data → read the new one → drop the old one in a later release.
**Where:** the rule in `backend/CONTEXT.md`; needed because old and new versions run side by side.
**Interview:** the same holds for events and APIs: add fields, never remove or rename them in one step.

### Graceful shutdown and connection draining

**What:** on SIGTERM, stop taking new work, finish the current work, then exit. Draining: first make sure that nobody sends new work.
**Where:** `DrainBeforeShutdown`, `spring.lifecycle.timeout-per-shutdown-phase`, `stop_grace_period`.
**Interview:** why wait before closing the port? Load balancers learn about it late. Order the timeouts: drain 5 s + finish 20 s < 40 s until Docker kills the process. Kubernetes has the same gap; there, a `preStop` sleep is common.

### Health check or canary check

**What:** healthy = the process started. A canary check asks whether users are served well.
**Where:** `canaryProblem` in `deploy.mjs`.
**Interview:** compare error rate and latency with the old version, over enough requests. With 9 requests, "no errors" means nothing.

### Passive health checks

**What:** a load balancer avoids a server after failed requests, for a while.
**Where:** nginx's `max_fails` and `fail_timeout`; switched off here.
**Interview:** useful with many servers. With one or two it can take out the last good one.

### Secrets

**What:** never in git, images or logs; readable only by who needs them.
**Where:** `secrets/`, mounted under `/run/secrets` (D-059).
**Interview:** why not environment variables? `docker inspect`, crash reports and child processes show them. Next step: Vault or a cloud secret manager, with rotation and an access log. A leaked secret must be replaced; deleting the commit isn't enough.

### Supply chain security

**What:** attacks through what you build with: libraries, base images, CI actions.
**Where:** pinned actions and tools, vulnerability scan (Grype), leaked-secret scan (Gitleaks), Dependabot, minimal permissions in `ci.yml`.
**Interview:** a scan finds *known* problems only. Failing on every finding makes people ignore it, so CI fails only on critical ones that have a fix. Next step: signed images and an SBOM (a list of everything inside).

### CI security in a public repo

**What:** anyone can open a pull request, and CI runs its code.
**Where:** read-only token by default, publishing only on pushes to `main`, no self-hosted runner.
**Interview:** why is `pull_request_target` dangerous? It gives the stranger's change access to your secrets if you check out their code.

## ⏸ Resume here

Phase 12 is built and waiting for the user's review (so are Phases 10 and 11). PLAN.md items the user may tick: all 5 Phase 12 items.
**Done on GitHub:** CI passed on `main` (`8cfc6f9`); all six images are published and public.
**Pending:**
- The first deployment of the published images (demo 17). So far only locally built ones were deployed.
- The user's GitHub ruleset: CI required for `main`.
- CI failed on `c716398`: `CachingTest` found a real bug. Cache evictions were sent but not waited for, so an old price could survive an admin's change for a moment (104 of 500 tries in a test). Fixed with `immediateWrites`; needs a commit and a push. `c716398` has no images; the newest published ones are `7fb2329`.
- Open question to the user: should Dependabot ignore new major Java versions?

**Next:** the Phase 13 plan was proposed on 2026-12-29 and waits for approval (local cluster: k3d). Copy the approved plan into its notes, as above.
