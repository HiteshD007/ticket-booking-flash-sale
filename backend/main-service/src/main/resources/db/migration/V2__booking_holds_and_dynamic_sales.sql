-- V2: seat holds in Postgres (D-018), idempotent checkout, dynamic sale coverage (D-020).

-- ─── match_seats: HELD state + optimistic-lock version ────────────────────────

ALTER TABLE match_seats DROP CONSTRAINT match_seats_status_check;
ALTER TABLE match_seats ADD CONSTRAINT match_seats_status_check
    CHECK (status IN ('AVAILABLE', 'HELD', 'BOOKED', 'BLOCKED'));

-- HELD or BOOKED ⇔ points at a booking. A HELD seat's expiry is its booking's expires_at (D-010),
-- so there's no separate held_until column that could disagree with it.
ALTER TABLE match_seats DROP CONSTRAINT match_seats_check;
ALTER TABLE match_seats ADD CONSTRAINT match_seats_booking_ck
    CHECK ((status IN ('HELD', 'BOOKED')) = (booking_id IS NOT NULL));

-- @Version for the optimistic strategy. Every native UPDATE on this table also bumps it,
-- otherwise an optimistic writer could miss a change made by native SQL.
ALTER TABLE match_seats ADD COLUMN version bigint NOT NULL DEFAULT 0;

-- ─── bookings: idempotency ────────────────────────────────────────────────────

-- No existing rows yet, so NOT NULL needs no backfill.
ALTER TABLE bookings ADD COLUMN idempotency_key varchar(64) NOT NULL;
-- SHA-256 of the request (match + sorted seats): same key + different body → 422, not a silent replay.
ALTER TABLE bookings ADD COLUMN request_hash varchar(64) NOT NULL;
-- Per user: two users can't collide even if their clients generate the same key.
ALTER TABLE bookings ADD CONSTRAINT bookings_idempotency_uq UNIQUE (user_id, idempotency_key);
-- "How many seats does this user already hold/own for this match?" (R1, D-001)
CREATE INDEX bookings_user_match_idx ON bookings (user_id, match_id);

-- ─── sales: dynamic coverage (D-020) ──────────────────────────────────────────

-- Sales may now overlap in time (block A and block B on sale together); best discount wins per seat.
ALTER TABLE sales DROP CONSTRAINT sales_no_overlap;
CREATE INDEX sales_match_starts_idx ON sales (match_id, starts_at);   -- the EXCLUDE's gist index served this before

ALTER TABLE sales ADD COLUMN scope varchar(10) NOT NULL DEFAULT 'ALL'
    CHECK (scope IN ('ALL', 'BLOCKS', 'SEATS'));

CREATE TABLE sale_blocks (
    sale_id  uuid NOT NULL REFERENCES sales (id) ON DELETE CASCADE,
    block_id uuid NOT NULL REFERENCES blocks (id),
    PRIMARY KEY (sale_id, block_id)
);

-- By seat_index, not seat id: it's the number the admin UI and the seat map use, and it's frozen
-- once a match exists (D-008), which is always true by the time a sale is created.
CREATE TABLE sale_seats (
    sale_id    uuid    NOT NULL REFERENCES sales (id) ON DELETE CASCADE,
    seat_index integer NOT NULL CHECK (seat_index >= 0),
    PRIMARY KEY (sale_id, seat_index)
);
