CREATE TABLE users (
    id         uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    phone      varchar(16)  NOT NULL UNIQUE,   -- E.164; one account per phone (D-002)
    name       varchar(100),
    role       varchar(20)  NOT NULL DEFAULT 'USER' CHECK (role IN ('USER', 'ADMIN')),
    created_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT users_phone_e164 CHECK (phone ~ '^\+[1-9][0-9]{6,14}$')
);

-- One row per login (device). Only a hash of the refresh token is stored: a leaked table can't be used to log in.
CREATE TABLE sessions (
    id            uuid        PRIMARY KEY,
    user_id       uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash    bytea       NOT NULL,   -- SHA-256 of the current refresh token
    previous_hash bytea,                  -- the one before it, accepted for a few seconds (two tabs at once)
    rotated_at    timestamptz NOT NULL,
    expires_at    timestamptz NOT NULL
);
CREATE INDEX sessions_expires_at_idx ON sessions (expires_at);
