# Phase 2: Database Design (build log + concepts)

> Built together with Phase 1 (its endpoints needed real tables). Build-first mode.
> **Concepts** = study list for after the project and for interviews: what it is · where it's used here · interview angles.

## Status vs PLAN.md

| Task | Status | Where |
| --- | --- | --- |
| Schema: stadium, stand, seat, match, sale, pricing, booking, payment, user | ✅ | `db/migration/V1__schema.sql` (13 tables); V2 in Phase 3 |
| Migrations with Flyway | ✅ | `db/migration/` (V1, V2); `ddl-auto: validate` |
| Seed data (stadium layout) | ✅ | `db/seed/V1_1__seed_dev.sql` |
| Normalization vs denormalization | 🟡 used, study later | `seats.stadium_id` (D-015), `total_capacity`, price snapshot |
| Indexes; `EXPLAIN ANALYZE` | 🟡 indexes built; `EXPLAIN` later | composite, partial, unique indexes in V1/V2 |
| Transactions and isolation levels | 🟡 used in Phase 3 | see Phase 3 concepts |
| SQL practice (JOINs, subqueries, `IN`/`EXISTS`, `EXCEPT`, `GROUP BY`/`HAVING`, window functions) | ⬜ theory pass | practice sheet on our schema, at the end |

## Build log

### Schema, migrations, seed ✅ (2026-12-23)

- **Flyway `V1__schema.sql`:** every table. Enums as varchar + CHECK (easy to extend; a PG `ENUM` can't drop values). Real FKs for now (one DB), dropped per service in Phase 7.
- **`seats.stadium_id` (denormalized):** the only way the DB can enforce `UNIQUE (stadium_id, seat_index)`, which the binary seat status (D-008) depends on. Set from the block in the constructor, so it can't disagree.
- **`sales_no_overlap`:** an `EXCLUDE` constraint (btree_gist) means two sales of one match can never overlap, so "which discount?" always has one answer. Checked by the DB, not just by app code. **Dropped in V2** (D-020: sales may overlap, best discount wins).
- **`stadiums.layout_version`:** a versioned layout URL, cacheable for days; a new import gives a new URL instead of a cache purge.
- **Seed in `db/seed/`**, separate from the schema, so prod can skip it. `ddl-auto: validate` makes the app fail at startup if an entity and its table drift apart.
- **Decisions:** D-015 (`seats.stadium_id`), D-017 (enums as varchar + CHECK, real FKs until Phase 7).
- **Later changes:** V2 (Phase 3) added HELD + `version` on `match_seats`, idempotency columns on `bookings`, `sale_blocks` / `sale_seats`, and dropped `sales_no_overlap` (D-020).

### Why `seat_index` exists (D-008, D-015)

**What:** each seat's fixed position number in its stadium: 0 … capacity−1.
**Why:** the seat map refreshes status about once a second. JSON with a UUID per seat is several MB for 100K seats. Instead:
- The **layout** (static, CDN-cached, versioned) lists each seat with x/y and `seat_index`. It's fetched once.
- `/seat-status` sends **only statuses, 2 bits each, in `seat_index` order**, with no ids. 100K seats = **25 KB** (our seed: 480 bytes).
- The client joins them: bit position N = the seat with `seat_index` N. **The position replaces the id.**

```text
seat_index:  0    1    2    3   …
bits:        00   10   00   11  …
             AVL  BKD  AVL  BLK
```

| Rule | Breaks without it |
| --- | --- |
| Unique per stadium (D-015) | Two seats share a slot → one shows the other's status |
| Contiguous from 0 | Wasted slots, or the positions don't line up |
| Never changes once published | Cached layouts point at the wrong seats. A layout change → `layout_version`++ → new URL |

Display only (A): a stale map can only cause a 409 at checkout, never a double booking (D-014).

## Concepts

### Spring Data JPA queries

**What:** derived queries (from the method name), JPQL `@Query`, constructor projections into records, native SQL, `@Modifying` bulk updates.
**Where:** `MatchRepository` (derived), `SeatRepository.findLayoutRows` (projection, no entities for 100K rows), `MatchSeatRepository` (native, bulk).
**Interview:** bulk updates skip the persistence context (cached entities go stale); when to use a projection vs an entity; the N+1 problem.

### `@Transactional(readOnly = true)`

**What:** marks a read-only transaction: Hibernate skips dirty checking, and the driver or DB may optimise.
**Where:** `MatchService` (class level), all the `get` / `list` methods.
**Interview:** what readOnly actually changes; joining a read-write transaction from a readOnly method.

### JDBC batching

**What:** send many INSERTs in one round trip (`hibernate.jdbc.batch_size=500`).
**Where:** layout import (`LayoutService.importLayout`, up to 200K seats); `INSERT … SELECT` for match seats.
**Interview:** IDENTITY ids disable batching (Hibernate needs the id right after each insert); UUID or SEQUENCE ids allow it.

### Flyway migrations

**What:** versioned SQL files run once, in order, recorded in `flyway_schema_history`.
**Where:** `db/migration/V1`, `V2`; `db/seed/V1_1` (dev data); `ddl-auto: validate` checks that entities match.
**Interview:** never edit an applied migration (checksum error) → add a new one; why not let Hibernate create the schema in production; zero-downtime migrations (expand → migrate → contract).

### Postgres constraints + indexes

**What:** CHECK, UNIQUE, FK, EXCLUDE constraints; B-tree, composite, partial indexes.
**Where:** `V1__schema.sql`: `UNIQUE (stadium_id, seat_index)` (D-015), the CHECK that BOOKED/HELD ⇔ booking_id is set, the partial index on pending bookings. `EXCLUDE` (btree_gist) was used for non-overlapping sales, then dropped in V2 (D-020).
**Interview:** partial index (indexes only the rows you query); leading-column rule for composite indexes; why integrity belongs in the DB and not only in code.

### Denormalization

**What:** copying data to make a constraint or a read possible or cheaper.
**Where:** `seats.stadium_id` (D-015), `stadiums.total_capacity`, the price snapshot on `booking_seats`.
**Interview:** the risk is drift → set it once / recompute on change; normalization vs denormalization trade-offs.

### Binary payload + bit packing (D-008)

**What:** 2 bits per seat in a byte array; the position in the array is the seat id.
**Where:** `SeatStatusCodec`, `/seat-status`; see "Why `seat_index` exists" above.
**Interview:** bandwidth math (several MB of JSON vs 25 KB); why a fixed, never-changing order matters.
