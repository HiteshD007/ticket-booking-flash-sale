-- V1: full schema for the modular monolith (D-009). Mirrors the JPA entities; `ddl-auto: validate` checks the match.
--
-- Conventions:
--   * uuid PKs with a DB default, so seed SQL can insert without the app (Hibernate still generates its own).
--   * Enums are varchar + CHECK: readable in psql, and adding a value is a one-line migration
--     (a Postgres ENUM type can't drop or rename values easily).
--   * Real FKs everywhere, even across modules (one DB for now). They are dropped per service at the Phase 7 split.
--   * Money is numeric(10,2), never float.

CREATE EXTENSION IF NOT EXISTS btree_gist;   -- lets the EXCLUDE on sales mix "=" (uuid) with "&&" (range)

-- ─── user module ──────────────────────────────────────────────────────────────

CREATE TABLE users (
    id             uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    phone          varchar(16)  NOT NULL UNIQUE,                       -- E.164, D-002
    phone_verified boolean      NOT NULL DEFAULT false,
    name           varchar(100),
    email          varchar(255),
    role           varchar(20)  NOT NULL DEFAULT 'USER' CHECK (role IN ('USER', 'ADMIN')),
    created_at     timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT users_phone_e164 CHECK (phone ~ '^\+[1-9][0-9]{6,14}$')
);

-- ─── seat module: physical layout (static, D-008) ─────────────────────────────

CREATE TABLE stadiums (
    id             uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    name           varchar(150) NOT NULL,
    country        varchar(100) NOT NULL,
    state          varchar(100),
    total_capacity integer      NOT NULL CHECK (total_capacity >= 0),  -- 0 until a layout is imported
    -- Bumped on every layout import. The layout URL carries it (?v=), so the CDN can cache it for days.
    layout_version integer      NOT NULL DEFAULT 1
);

CREATE TABLE stands (
    id          uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    stadium_id  uuid         NOT NULL REFERENCES stadiums (id),
    name        varchar(100) NOT NULL,
    gate_number varchar(20),
    UNIQUE (stadium_id, name)
);

CREATE TABLE blocks (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    stand_id   uuid        NOT NULL REFERENCES stands (id),
    tier       varchar(20) NOT NULL CHECK (tier IN ('LOWER', 'UPPER', 'HOSPITALITY', 'CORPORATE_BOX')),
    block_code varchar(20) NOT NULL,
    is_covered boolean     NOT NULL DEFAULT false,
    UNIQUE (stand_id, block_code)
);

CREATE TABLE seats (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    block_id    uuid        NOT NULL REFERENCES blocks (id),
    -- Denormalized (block → stand → stadium) only so the DB can enforce "seat_index unique per stadium".
    -- The binary seat-status payload (D-008) depends on it; a duplicate index would show the wrong seat.
    stadium_id  uuid        NOT NULL REFERENCES stadiums (id),
    row_label   varchar(10) NOT NULL,
    seat_number integer     NOT NULL CHECK (seat_number > 0),
    seat_index  integer     NOT NULL CHECK (seat_index >= 0),
    seat_type   varchar(20) NOT NULL DEFAULT 'STANDARD'
                CHECK (seat_type IN ('STANDARD', 'VIP', 'WHEELCHAIR', 'RESTRICTED_VIEW')),
    is_active   boolean     NOT NULL DEFAULT true,
    UNIQUE (block_id, row_label, seat_number),
    UNIQUE (stadium_id, seat_index)
);

-- ─── match module ─────────────────────────────────────────────────────────────

CREATE TABLE matches (
    id         uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    stadium_id uuid         NOT NULL REFERENCES stadiums (id),
    home_team  varchar(100) NOT NULL,
    away_team  varchar(100) NOT NULL,
    starts_at  timestamptz  NOT NULL,
    status     varchar(20)  NOT NULL DEFAULT 'SCHEDULED' CHECK (status IN ('SCHEDULED', 'COMPLETED', 'CANCELLED')),
    created_at timestamptz  NOT NULL DEFAULT now(),
    CHECK (home_team <> away_team)
);
-- "Upcoming matches" (F2): WHERE starts_at >= now() ORDER BY starts_at
CREATE INDEX matches_starts_at_idx ON matches (starts_at);

CREATE TABLE sales (
    id               uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    match_id         uuid         NOT NULL REFERENCES matches (id),
    name             varchar(100) NOT NULL,
    starts_at        timestamptz  NOT NULL,
    ends_at          timestamptz  NOT NULL,
    discount_percent integer      NOT NULL CHECK (discount_percent BETWEEN 0 AND 100),
    CHECK (ends_at > starts_at),
    -- No two sales of one match may overlap: otherwise "which discount applies?" has two answers.
    -- '[)' = start inclusive, end exclusive, so back-to-back sales are allowed.
    CONSTRAINT sales_no_overlap EXCLUDE USING gist (
        match_id WITH =,
        tstzrange(starts_at, ends_at, '[)') WITH &&
    )
);

CREATE TABLE refund_policy_tiers (
    id                     uuid    PRIMARY KEY DEFAULT gen_random_uuid(),
    match_id               uuid    NOT NULL REFERENCES matches (id),
    min_hours_before_start integer NOT NULL CHECK (min_hours_before_start >= 0),
    refund_percent         integer NOT NULL CHECK (refund_percent BETWEEN 0 AND 100),
    UNIQUE (match_id, min_hours_before_start)
);

-- ─── seat module: per-match inventory and prices ──────────────────────────────

CREATE TABLE match_block_prices (
    id       uuid          PRIMARY KEY DEFAULT gen_random_uuid(),
    match_id uuid          NOT NULL REFERENCES matches (id),
    block_id uuid          NOT NULL REFERENCES blocks (id),
    price    numeric(10,2) NOT NULL CHECK (price > 0),
    UNIQUE (match_id, block_id)
);

-- The hot table in a flash sale. Rows kept narrow on purpose (no price, D-013).
CREATE TABLE match_seats (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    match_id   uuid        NOT NULL REFERENCES matches (id),
    seat_id    uuid        NOT NULL REFERENCES seats (id),
    status     varchar(20) NOT NULL DEFAULT 'AVAILABLE' CHECK (status IN ('AVAILABLE', 'BOOKED', 'BLOCKED')),
    booking_id uuid,       -- FK added below, once bookings exists
    UNIQUE (match_id, seat_id),   -- also serves "all seats of a match" (match_id is the leading column)
    -- BOOKED ⇔ has a booking. Catches a half-done confirm or release.
    CHECK ((status = 'BOOKED') = (booking_id IS NOT NULL))
);

-- ─── booking module ───────────────────────────────────────────────────────────

CREATE TABLE bookings (
    id           uuid          PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id      uuid          NOT NULL REFERENCES users (id),
    match_id     uuid          NOT NULL REFERENCES matches (id),
    status       varchar(20)   NOT NULL DEFAULT 'PENDING_PAYMENT'
                 CHECK (status IN ('PENDING_PAYMENT', 'CONFIRMED', 'EXPIRED', 'FAILED', 'CANCELLED')),
    expires_at   timestamptz   NOT NULL,                               -- D-010
    total_amount numeric(10,2) NOT NULL CHECK (total_amount >= 0),
    created_at   timestamptz   NOT NULL DEFAULT now(),
    updated_at   timestamptz   NOT NULL DEFAULT now()
);
-- Booking history (F10): WHERE user_id = ? ORDER BY created_at DESC
CREATE INDEX bookings_user_created_idx ON bookings (user_id, created_at DESC);
-- Expiry sweeper: only the few pending rows are indexed (partial index), not the millions of finished ones.
CREATE INDEX bookings_pending_expiry_idx ON bookings (expires_at) WHERE status = 'PENDING_PAYMENT';

ALTER TABLE match_seats
    ADD CONSTRAINT match_seats_booking_fk FOREIGN KEY (booking_id) REFERENCES bookings (id);
CREATE INDEX match_seats_booking_idx ON match_seats (booking_id) WHERE booking_id IS NOT NULL;

CREATE TABLE booking_seats (
    id            uuid          PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id    uuid          NOT NULL REFERENCES bookings (id) ON DELETE CASCADE,   -- child rows live and die with the booking
    match_seat_id uuid          NOT NULL REFERENCES match_seats (id),
    price         numeric(10,2) NOT NULL CHECK (price >= 0),           -- snapshot of what was paid
    UNIQUE (booking_id, match_seat_id)
);
-- "Which bookings touched this seat?" (support, refunds)
CREATE INDEX booking_seats_match_seat_idx ON booking_seats (match_seat_id);

-- ─── payment module ───────────────────────────────────────────────────────────

CREATE TABLE payments (
    id                 uuid          PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id         uuid          NOT NULL REFERENCES bookings (id),
    gateway_order_id   varchar(100)  NOT NULL UNIQUE,                  -- how a webhook finds its row
    gateway_payment_id varchar(100),
    amount             numeric(10,2) NOT NULL CHECK (amount > 0),
    currency           varchar(3)    NOT NULL,
    status             varchar(20)   NOT NULL DEFAULT 'CREATED'
                       CHECK (status IN ('CREATED', 'CAPTURED', 'FAILED', 'REFUND_PENDING', 'REFUNDED')),
    refund_amount      numeric(10,2) CHECK (refund_amount >= 0),
    created_at         timestamptz   NOT NULL DEFAULT now(),
    updated_at         timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX payments_booking_idx ON payments (booking_id);
