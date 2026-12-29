-- Same tables as in each service's migrations (main-service V4 + V7, payment-service V1 + V2).
CREATE TABLE outbox (
    id              uuid         PRIMARY KEY,
    type            varchar(100) NOT NULL,
    payload         jsonb        NOT NULL,
    created_at      timestamptz  NOT NULL,
    attempts        int          NOT NULL DEFAULT 0,
    next_attempt_at timestamptz  NOT NULL,
    sent_at         timestamptz,
    traceparent     varchar(55)
);
CREATE TABLE processed_events (
    queue        varchar(100) NOT NULL,
    event_id     uuid         NOT NULL,
    processed_at timestamptz  NOT NULL,
    PRIMARY KEY (queue, event_id)
);
