# Phase 1: Main Service (revision notes)

## 1. IoC container and dependency injection

**What:** you don't create your objects with `new`. The **container** (`ApplicationContext`) creates them, wires them together and manages their lifecycle. An object the container manages is called a **bean**.
**IoC (Inversion of Control):** control over creating and wiring objects moves from your code to the framework.

### TS analogy

| Node / TS | Spring |
| --- | --- |
| `export const db = new Pool()` + `import { db }` (the module cache acts as a singleton) | A bean (singleton by default) |
| Wiring by hand in `main.ts`: `new BookingService(new BookingRepo(db))` | The container builds the graph for you |
| NestJS `@Injectable()` + constructor params | `@Service` + constructor params (almost the same idea) |
| `undefined` dependency found **at runtime** | Missing bean → **the app refuses to start** (fails fast) |

### How Boot finds beans

`@SpringBootApplication` = 3 annotations:

| Annotation | Does |
| --- | --- |
| `@ComponentScan` | Scans `com.cricket.ticketing` **and its subpackages** for `@Component` and its variants |
| `@EnableAutoConfiguration` | Adds beans from the starters (DataSource, RedisTemplate, …) **only if** conditions match |
| `@Configuration` | This class may declare `@Bean` methods |

- Stereotypes: `@Component` (generic) · `@Service` · `@Repository` (also turns DB exceptions into Spring's `DataAccessException`) · `@Controller`/`@RestController`.
- `@Bean` method in a `@Configuration` class: for classes you **can't annotate** (third-party, e.g. a `Clock` or an HTTP client).
- Gotcha: a class **outside** `com.cricket.ticketing` is never scanned. That's why the main class sits at the root package.

### Startup, step by step

1. **Scan + auto-config → `BeanDefinition`s.** These are *recipes* (class, scope, dependencies), not objects yet.
2. Auto-config is **conditional**: `@ConditionalOnClass` (is the library on the classpath?), `@ConditionalOnMissingBean` (did the user define their own?), `@ConditionalOnProperty`.
   e.g. `DataSource` is created because `spring-boot-starter-data-jpa` is on the classpath and `spring.datasource.url` is set.
3. `BeanFactoryPostProcessor`s can change the recipes (e.g. resolving `${...}` placeholders).
4. **Create the singletons eagerly**, dependencies first (the graph is sorted).
5. `BeanPostProcessor`s can **wrap** each bean → this is where proxies come from (topic 3).
6. Context ready → Tomcat accepts requests.

### Injection styles

| Style | Verdict | Why |
| --- | --- | --- |
| **Constructor** | ✅ Use this | `final` fields; testable with plain `new` (no Spring needed); a circular dependency fails at startup; all dependencies visible in one place |
| Setter | Rare | Only for truly optional dependencies |
| Field `@Autowired` | ❌ Avoid | Can't be `final`; hides dependencies; tests need reflection or Spring |

- One constructor → no `@Autowired` needed.
- Resolved **by type**. Two beans of the same type → mark one `@Primary`, or pick with `@Qualifier("name")`. Zero → startup error.

### Why a container over the alternatives

- **Manual wiring:** fine for 5 classes. Painful with 100, and you can't slip proxies in (transactions, caching, security) without editing every call site.
- **Service locator** (`context.getBean(X.class)` everywhere): hides dependencies and is hard to test. Use constructor injection instead.

### Try it (no code)

Run the app with `--debug` (IntelliJ: Run config → Program arguments, or `mvn spring-boot:run -Dspring-boot.run.arguments=--debug`). Read the **CONDITIONS EVALUATION REPORT**:
- Find `DataSourceAutoConfiguration` under *Positive matches*. Which condition matched?
- Find one auto-config under *Negative matches* and say why it was skipped.

### Check questions

1. You add `PricingService` in `com.cricket.pricing`. The app can't find it. Why?
2. Why does constructor injection let you unit-test `BookingService` without starting Spring?
3. You define your own `DataSource` `@Bean`. What happens to Boot's auto-configured one, and which condition causes that?

### Answers

1. Scanning starts at the main class's package (`com.cricket.ticketing`) and covers its **subpackages**. `com.cricket.pricing` is a sibling package, so it's never scanned. Fix: move it to `com.cricket.ticketing.pricing`, or use `@SpringBootApplication(scanBasePackages = "com.cricket")` (rarely worth it).
2. With constructor injection, the dependencies are plain constructor arguments, so a test calls `new BookingService(fakeRepo, fakeClock)`. There's no container and no reflection, and the test runs in milliseconds. With field `@Autowired`, the field is private and set by Spring, so the test has to start Spring or use reflection to fill it in.
3. Boot's bean is **never created**, not overwritten. `DataSourceAutoConfiguration` is guarded by `@ConditionalOnMissingBean(DataSource.class)`: it sees yours and backs off. ("Back off" is the Boot term.)
   - Real **overriding** (two beans with the same name) is **disabled** in Boot, so startup fails. That's on purpose: a silent override hides bugs.

---

> **2026-12-23: switched to build-first.** The rest of this file is a short build log. Theory comes at the end.

## Build log (built together with Phase 2)

### Step 1: error format ✅ (2026-12-23)

- **Errors = `ProblemDetail` + `code`:** a standard format (RFC 9457) that Spring supports natively, versus inventing our own shape. Four base exceptions: 404, 409, 410, 422.
- The schema, migrations and seed from this step are Phase 2: see [phase-2-database.md](phase-2-database.md).

### Layout and seat colouring on the frontend (D-008, D-012)

**Layout** = static: stadium → stand → block → row → seat (`seat_index`, type, later x/y). `GET /stadiums/{id}/layout?v=N` is CDN-cached for days and fetched once. Prices (~100 rows) and status (2 bits per seat) are separate because they change at different speeds.

**SVG vs Canvas** (decided in Phase 5):

| | SVG | Canvas |
| --- | --- | --- |
| Model | Each seat is a DOM element | A pixel bitmap |
| Click/hover | Free (`onClick`) | Manual: mouse x/y → nearest seat |
| Scale | A few thousand elements | 100K+ |

**Likely pick: two levels, both SVG.** (1) A stadium overview of ~100 block shapes, coloured by % available. (2) Click a block → its ~160–500 seats. Never more than a few hundred elements on screen. Canvas only if all seats must be visible at once.

**Positions:** x/y per seat (from the import) **or** computed from block geometry + row/number. That's Phase 5: a migration + a `layout_version` bump. Step 2's layout has no x/y yet.

**Colouring:**
1. Load: layout → draw in grey · prices → tooltips · `/seat-status` → colour each seat.
2. Decode: `(buf[i >> 2] >> ((i & 3) * 2)) & 0b11` → 0 AVAILABLE · 1 HELD · 2 BOOKED · 3 BLOCKED.
3. Events: a hold, payment or expiry → server publishes `{seatIndex, status}` (Redis Pub/Sub → WebSocket, Phase 6) → the client recolours that one seat. Before Phase 6: poll `/seat-status` every 1–2 s (25 KB, micro-cached).
4. Your own selection = local React state (D-004). Colours are a hint; the server decides at checkout (D-014) → 409 "seat just taken".

Step 2's `/seat-status` reads Postgres only, so there's no HELD until holds exist (Phases 3–4).

### Step 2: browse + admin endpoints ✅ (2026-12-23)

- **One-way module dependency: `match → seat`.** Match calls seat's public services, never its repositories. Seat never calls match (it finds a match's stadium via `match_seats`). No cycle, so Phase 7 can split them.
- **Match creation = match row + `match_seats` in one transaction**, via a native `INSERT … SELECT` (rows never leave Postgres) instead of `saveAll` on 60K entities.
- **Layout import is refused once a match exists** (`LAYOUT_IN_USE`): seat_index is published and frozen (D-008). It assigns seat_index in payload order, and saves seats with JDBC batching (500 per round trip).
- **Layout read = one flat projection query** ordered by seat_index, grouped in memory. No entities, so no N+1 and no dirty checking for 100K rows.
- **Seat status:** a missing `match_seats` row (inactive seat) encodes as BLOCKED, never AVAILABLE.
- **Admin rules return clear codes before the DB guard** (e.g. `SALE_OVERLAP` before the EXCLUDE constraint). The DB still catches races.
- **`Clock` bean:** services never call `Instant.now()`, so tests can fix the time.
- **Tests:** unit tests with `new Service(mocks)`; integration tests share one context through `IntegrationTest` (`@Transactional` rollback).

## Concepts (Phase 1)

> Database concepts (JPA queries, batching, Flyway, constraints, denormalization, bit packing) are in [phase-2-database.md](phase-2-database.md).

> Study list for after the project and for interviews: what it is · where it's used here · interview angles.

### IoC container + dependency injection

**What:** Spring creates your objects (beans), wires their dependencies and manages their lifecycle; you don't call `new`.
**Where:** every `@Service` / `@Repository` / `@RestController`; all use constructor injection (e.g. `BookingService`).
**Interview:** constructor vs field injection (final fields, testable with `new`, fails fast); `@Primary` vs `@Qualifier`; what `@SpringBootApplication` contains; component scan only covers the main class's package and below. Full teaching notes: section 1 above.

### Bean lifecycle and scopes

**What:** a bean goes definition → instance → dependencies injected → `@PostConstruct` → (proxy-wrapped) → ready → `@PreDestroy`. Scopes: singleton (default), prototype, request, session.
**Where:** every bean here is a singleton, so services must be stateless (no per-request fields).
**Interview:** injecting a prototype into a singleton (you get it once); why singletons must be thread-safe.

### Auto-configuration + conditions

**What:** starters add beans only when conditions match (`@ConditionalOnClass`, `@ConditionalOnMissingBean`, `@ConditionalOnProperty`).
**Where:** the DataSource, Flyway, Redis and Jackson beans are all auto-configured; `BookingExpiryJob` uses `@ConditionalOnProperty` itself.
**Interview:** how to override a Boot default (define your own bean → Boot backs off); `--debug` prints the conditions report.

### Proxies (JDK vs CGLIB)

**What:** Spring wraps beans in a proxy to add behaviour around method calls (transactions, caching, security, async). JDK proxies need an interface; CGLIB subclasses the class.
**Where:** every `@Transactional` service. Self-invocation trap: see Phase 3 concepts (`BookingWriter`).
**Interview:** why `@Transactional` on a private method or a `this.call()` does nothing; final classes and methods can't be CGLIB-proxied.

### Layered architecture + DTOs

**What:** controller (HTTP) → service (business rules, transactions) → repository (DB). DTOs at the API boundary; entities stay inside.
**Where:** every module; DTOs are Java records (`seat/dto`, `match/dto`, `booking/dto`).
**Interview:** why not return entities (lazy-loading errors, leaking internal fields, the API changing whenever the table changes); mapping by hand vs MapStruct.

### REST design

**What:** nouns in paths, HTTP verbs for actions, correct status codes, pagination, versioning.
**Where:** `/api/v1/...`; 201 + `Location` on create; PUT replaces (layout, refund policy) vs PATCH changes part of a resource (seats); `PageResponse` with 0-based pages.
**Interview:** 400 vs 422 vs 409 vs 410; PUT vs PATCH vs POST idempotency; offset vs cursor pagination; URL vs header versioning.

### Global error handling (`@RestControllerAdvice` + ProblemDetail, D-016)

**What:** one class turns every exception into one JSON error shape (RFC 9457) plus our `code`.
**Where:** `common/exception/GlobalExceptionHandler`, base exceptions (404/409/410/422/401).
**Interview:** why a machine-readable `code`; never leak stack traces or SQL; how `ResponseEntityExceptionHandler` covers Spring's own errors.

### Bean Validation

**What:** annotations on DTOs (`@NotBlank`, `@Size`, `@Min`, `@Valid` for nested objects) are checked before the controller method runs → 400 with every bad field.
**Where:** all request records; method-parameter validation on `page` / `size`.
**Interview:** format rules (400, annotations) vs business rules (422, service code); the DB as the last guard (CHECK constraints).

### Testing: unit vs integration

**What:** unit tests = `new Service(mocks)`, no Spring, milliseconds. Integration tests = the real app + a real Postgres in Testcontainers.
**Where:** `*ServiceTest` (unit); `IntegrationTest` base + `MockMvcTester` (integration); Spring caches one context across classes.
**Interview:** why not H2 for tests (different SQL dialect, no `FOR UPDATE SKIP LOCKED` or `EXCLUDE`); `@WebMvcTest` (only the web layer) vs `@SpringBootTest` (everything); test context caching.

### Docker (pulled forward from Phase 12)

**What:** multi-stage builds, layered jars, compose profiles and healthchecks.
**Where:** `backend/main-service/Dockerfile`, `backend/compose.yaml`, `frontend/Dockerfile`.
**Interview:** why multi-stage (small image, no build tools); layer caching order; `depends_on` + `service_healthy`; container ports vs host ports; Next.js `NEXT_PUBLIC_*` is fixed at build time.

## Status

Phase 1 built and reviewed. PLAN.md items the user may tick: layered arch, DTOs, REST design, exception handling, validation, OpenAPI, tests. The active ⏸ marker is in `phase-3-booking-locking.md`.
