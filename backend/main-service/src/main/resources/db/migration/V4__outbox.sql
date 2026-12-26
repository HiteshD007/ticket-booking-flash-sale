-- Events waiting for RabbitMQ, written in the same transaction as the change they describe (D-037).
CREATE TABLE outbox (
    id              uuid         PRIMARY KEY,              -- also the message id: consumers use it to skip repeats
    type            varchar(100) NOT NULL,                 -- routing key, e.g. booking.confirmed
    payload         jsonb        NOT NULL,
    created_at      timestamptz  NOT NULL,
    attempts        int          NOT NULL DEFAULT 0,
    next_attempt_at timestamptz  NOT NULL,                 -- moves back after a failure, so one bad event can't block the rest
    sent_at         timestamptz                            -- RabbitMQ has it; says nothing about the consumer
);

-- Partial: only unsent rows, so it stays tiny however many sent rows are kept.
CREATE INDEX outbox_unsent_idx ON outbox (next_attempt_at) WHERE sent_at IS NULL;

-- Events already handled. RabbitMQ delivers at least once, so repeats are normal (D-038).
-- Keyed by queue too: two queues of this service may each handle the same event.
CREATE TABLE processed_events (
    queue        varchar(100) NOT NULL,
    event_id     uuid         NOT NULL,
    processed_at timestamptz  NOT NULL,
    PRIMARY KEY (queue, event_id)
);
CREATE INDEX processed_events_age_idx ON processed_events (processed_at);   -- for the daily cleanup
