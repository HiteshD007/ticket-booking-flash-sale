-- For the messaging library, same as main-service's V4. This service publishes nothing, so its outbox stays empty.
CREATE TABLE outbox (
    id              uuid         PRIMARY KEY,
    type            varchar(100) NOT NULL,
    payload         jsonb        NOT NULL,
    created_at      timestamptz  NOT NULL,
    attempts        int          NOT NULL DEFAULT 0,
    next_attempt_at timestamptz  NOT NULL,
    sent_at         timestamptz
);
CREATE INDEX outbox_unsent_idx ON outbox (next_attempt_at) WHERE sent_at IS NULL;

CREATE TABLE processed_events (
    queue        varchar(100) NOT NULL,
    event_id     uuid         NOT NULL,
    processed_at timestamptz  NOT NULL,
    PRIMARY KEY (queue, event_id)
);
CREATE INDEX processed_events_age_idx ON processed_events (processed_at);
