CREATE TABLE payments (
    id                 uuid          PRIMARY KEY,
    booking_id         uuid          NOT NULL,             -- lives in main-service's database: no foreign key possible
    user_id            uuid          NOT NULL,
    amount             numeric(10,2) NOT NULL CHECK (amount > 0),
    currency           varchar(3)    NOT NULL,
    status             varchar(20)   NOT NULL
                       CHECK (status IN ('CREATED', 'CAPTURED', 'FAILED', 'REFUND_PENDING', 'REFUNDED')),
    pay_by             timestamptz   NOT NULL,
    gateway_order_id   varchar(100)  UNIQUE,
    checkout_url       varchar(500),
    gateway_payment_id varchar(100),
    gateway_refund_id  varchar(100),
    refund_reason      varchar(40),
    next_check_at      timestamptz   NOT NULL,
    created_at         timestamptz   NOT NULL,
    updated_at         timestamptz   NOT NULL
);

-- One open payment per booking: a double click can't create two. After a failure a new one is allowed (D-040).
-- User and amount are included so nobody else's request can ever be reused for this one.
CREATE UNIQUE INDEX payments_one_open ON payments (booking_id, user_id, amount) WHERE status = 'CREATED';
CREATE INDEX payments_unfinished_idx ON payments (next_check_at) WHERE status IN ('CREATED', 'REFUND_PENDING');

-- For the messaging library, same as main-service's V4.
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
