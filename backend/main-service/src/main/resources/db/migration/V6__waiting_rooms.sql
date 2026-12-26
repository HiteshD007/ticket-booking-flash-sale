-- A row = this match has a waiting room (D-045). The queue itself is in Redis: it's short-lived and changes constantly.
CREATE TABLE waiting_rooms (
    match_id   uuid        PRIMARY KEY REFERENCES matches (id),
    opens_at   timestamptz NOT NULL,                          -- until then people gather; their order is random
    max_active int         NOT NULL CHECK (max_active > 0)    -- how many may shop at the same time
);
