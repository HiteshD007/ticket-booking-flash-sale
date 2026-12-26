package com.cricket.messaging;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Saves an event together with the change it describes: both commit or neither does. Publishing to RabbitMQ
 * directly could announce a change that then rolls back, or lose the event in a crash right after the commit.
 */
@Service
public class Outbox {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;

    Outbox(JdbcClient jdbc, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    /** MANDATORY: outside a transaction there is nothing to tie the event to, so that's a bug and throws. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID publish(String type, Object payload) {
        UUID id = UUID.randomUUID();
        OffsetDateTime now = clock.instant().atOffset(ZoneOffset.UTC);
        jdbc.sql("""
                INSERT INTO outbox (id, type, payload, created_at, next_attempt_at)
                VALUES (:id, :type, CAST(:payload AS jsonb), :now, :now)
                """)
                .param("id", id).param("type", type).param("payload", json.writeValueAsString(payload)).param("now", now)
                .update();
        return id;
    }
}
