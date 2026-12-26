# Phase 7: Microservices & API Gateway (build log + concepts)

> Build-first mode. **Concepts** = study list for after the project and for interviews:
> what it is · where it's used here · interview angles.

## Build log

### auth-service, API gateway, login ✅ (2026-12-23)

- **auth-service** (`backend/auth-service`, port 8081): `POST /api/v1/auth/{otp,login,refresh,logout}` and the public key at `/.well-known/jwks.json`. First login = sign-up.
- **OTP** in Redis, checked by a Lua script (atomic): 5 minutes, 5 tries, 30 s between codes, 5 codes an hour per phone.
- **Sessions:** one row per login, holding only a hash of the refresh token. Each refresh replaces it. An old one used again ends the session, with a 10 s grace period for two tabs refreshing at once.
- **main-service:** `SecurityConfig` checks the JWT and roles; `@CurrentUserId` replaces the `X-User-Id` header. V3 drops the `users` table. Paths are **closed by default**.
- **Gateway** (`backend/api-gateway`, port 8000): routes, checks tokens, spreads load over the instances (round-robin DNS, refreshed every 5 s). An unreachable service → 503, so nginx can serve its old copy.
- **Databases:** `infra/postgres/init-databases.sh` creates one database and login per service. It runs on every container start, so it also upgrades an existing volume.
- **Frontend:** access token only in memory, `lib/api/session.ts`; login page; the selected seats survive the login.

**Problems found while testing:**

| Problem | Cause | Fix |
| --- | --- | --- |
| WebSocket 403 in browsers, fine with curl | the gateway compares `Origin` with `Host`; nginx's `$host` drops the port | `$http_host` |
| A stopped service took 4 s to fail | slow DNS lookup | 1 s limit |
| Login gave a 500 with Redis down | the Redis timeout wasn't handled | 503 `LOGIN_UNAVAILABLE` |

**Checked:** 2,000 viewers through nginx and the gateway: p50 133 ms, p99 242 ms, 0 missed. One of two instances killed under load (40 parallel clients, ~7,900 requests): 17 answers of 503, slowest 1.1 s, traffic returned to it after the restart. Those 17 were requests in progress; retries come in Phase 10.

**Known limits:** one gateway and one auth-service (each a single point of failure until Phase 13). In dev, auth-service creates a new signing key at each start; set `auth.private-key` to run two of them.

## Plan (approved 2026-12-23)

```text
Browser → nginx (cache) → API gateway → auth-service → auth database + Redis (OTPs)
                                      → main-service (×2) → ticketing database + Redis
```

1. **auth-service:** phone OTP, access + refresh tokens, logout (D-029, D-031).
2. **main-service:** user from the token, ADMIN for `/admin/**`, `users` table and its foreign key dropped.
3. **Gateway:** Spring Cloud Gateway: routing, token check, WebSocket. Private network: services have no public ports (D-030).
4. **Frontend:** login page, silent refresh, logout. Browsing stays public; checkout keeps the selected seats.
5. **Checks:** forged, expired and reused tokens, a normal user on admin URLs, calling main-service directly; all 8 demos again.

## Questions I asked

### Why isn't auth-service called on every request?

**Short answer:** the token proves itself.

| | Ask auth-service every time | JWT (ours) |
| --- | --- | --- |
| Token | random string; only auth-service knows what it means | user id, role, expiry + signature |
| Per request | one network call | a calculation |
| auth-service down | nobody can check out | logged-in users keep going until their token expires |
| Cancel a token | at once | not before it expires (15 min) |

- auth-service signs with its **private** key. The others hold the **public** key, which can check a signature but not create one. Change one character (`role: ADMIN`) and the signature no longer matches → 401.
- Like a passport: border control checks it without phoning the office that issued it.
- auth-service is still called for login, refresh (about every 15 min), logout, and now and then for the public key.
- Node: `express-session` with a store lookup vs `jwt.verify(token, publicKey)`.

### Isn't checking the token the gateway's job? Why does main-service check it too?

**Short answer:** gateway-only works, but then main-service must believe a header that anyone inside the network can write.

- `X-User-Role: ADMIN` is just text. An exposed port, a hacked service or one route that forgets to strip the header is enough.
- A forwarded JWT can be verified wherever it came from. Cost: well under a millisecond of CPU, no network call.
- **Different jobs.** Gateway: "is this token valid?" (rejects early; one place for routing and rate limits). main-service: "may this user do *this*?" (is it their booking?).
- Gateway-only is fine when the network guarantees who is calling, e.g. with mTLS.

### Why not `req.user = decodedUser` in the gateway, then send the request on?

**Short answer:** `req.user` lives in the memory of one process, and the gateway and main-service are two.

- In one Express app, the middleware and the route share the same `req` object.
- A gateway sends a **new HTTP request**: method, URL, headers, body. A JS property isn't part of that, so it stays behind. Whatever must travel goes in a header.
- main-service builds its own `req.user` after checking the token: `@AuthenticationPrincipal Jwt user`.

### Can main-service accept requests only from the gateway?

**Short answer:** yes, and we do it with a private network.

| Way | How | Here |
| --- | --- | --- |
| Private network | no public port; only the gateway is on both networks | ✅ |
| Shared-secret header | gateway adds it, main-service requires it | ❌ if it leaks, anyone can use it |
| mTLS | the gateway proves itself with a certificate | later; a service mesh does it in Kubernetes |

- The JWT check stays: the network says *where* a request comes from, the token says *who* it's for. auth-service shares the private network, so if it were hacked it could call main-service.
- Like an office: the front door keeps strangers out, but the server room has its own lock.

## Concepts

### Monolith vs microservices

**What:** one deployable vs several that talk over the network.
**Where:** auth split out; match, seat and booking kept together (D-028).
**Interview:** split for independent scaling, releases or teams, not for tidiness. Cost: network failures, no shared transactions, more to run. "Start with a modular monolith" is a strong answer.

### API gateway

**What:** one entry point that routes and handles what every service needs (auth, rate limits, logging).
**Where:** `backend/api-gateway`.
**Interview:** vs reverse proxy (nginx): overlap is large; the gateway knows about tokens and routes per service. Keep business logic out of it. It must be scaled, or it's a single point of failure.

### JWT, RS256 and JWKS

**What:** a signed (not encrypted) token: header.payload.signature. JWKS = the standard way to publish the public key.
**Where:** `AccessTokens`, `JwksController`, `SecurityConfig` in the gateway and main-service.
**Interview:** RS256 vs HS256 (shared secret: every verifier could also create tokens). Attacks: `alg: none`, changed payload, wrong issuer; all in `SecurityTest`. Never put secrets in the payload. Key rotation works through the key id (`kid`).

### Access + refresh tokens, rotation

**What:** short-lived token for requests, long-lived one to get new ones. Rotation: each refresh token works once.
**Where:** `SessionService`.
**Interview:** why two? Short life limits theft; long life avoids logging in all day. How to log out a JWT: short expiry, or a deny list (which brings back a lookup). Reuse of an old refresh token = theft signal.

### Where to keep tokens in the browser

**What:** `localStorage` can be read by any injected script (XSS); an httpOnly cookie can't, but is sent automatically (CSRF).
**Where:** access token in memory, refresh token in an httpOnly, `SameSite=Strict` cookie limited to `/api/v1/auth`.
**Interview:** XSS vs CSRF, and which defence stops which.

### OTP login

**What:** proves someone has the phone.
**Where:** `OtpService`.
**Interview:** six digits are guessable, so limits matter most. One error text for wrong and expired. SMS can be intercepted (SIM swap); limits also cap the SMS bill (SMS pumping).

### OAuth2 and OpenID Connect

**What:** OAuth2 lets an app act for you without your password; OIDC adds "who is this?" (Log in with Google).
**Where:** not built (D-031), but main-service and the gateway are standard OAuth2 *resource servers*, so another issuer could replace auth-service.
**Interview:** Authorization Code + PKCE flow: redirect to Google → code → your server swaps it for tokens.

### Authentication vs authorization

**What:** who are you (401) vs may you do this (403).
**Where:** gateway: valid token. main-service: role, and "is this your booking?" (404, so ids aren't revealed).
**Interview:** the ownership check is the one people forget (IDOR, OWASP number 1).

### Service discovery and load balancing

**What:** finding a service's current addresses. Client-side (Eureka) or by name through DNS (Docker, Kubernetes).
**Where:** `services.main` in the gateway; `roundRobinDns()`.
**Interview:** DNS answers are cached, so watch the TTL. DNS knows nothing about load or slow instances.

### Database per service

**What:** each service owns its data; others ask through its API.
**Where:** `ticketing` and `auth` with separate logins (D-033).
**Interview:** you lose foreign keys and joins across services: `bookings.user_id` now relies on the verified token. Deleting a user would need an event (Phase 8).

### Sync vs async, REST vs gRPC

**What:** sync = wait for the answer; async = send an event and go on.
**Where:** on a normal request no service calls another; only the public key is fetched. Events come in Phase 8.
**Interview:** sync calls in a chain multiply failure (99.9% × 99.9%). gRPC: binary, typed, faster, good inside; REST: simple, cacheable, good for browsers.

### Defence in depth

**What:** several independent protections, so one mistake isn't enough.
**Where:** private network + gateway check + service check + closed by default.
**Interview:** "zero trust": being inside the network proves nothing.

### Open redirect

**What:** `/login?next=https://evil.example` sends people to a fake site right after logging in.
**Where:** `safeNext` in `lib/login-redirect.ts`.
**Interview:** check with a URL parser, not `startsWith("/")`: `//evil.example` passes that.
