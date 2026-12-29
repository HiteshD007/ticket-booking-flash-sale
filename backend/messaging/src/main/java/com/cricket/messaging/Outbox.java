package com.cricket.messaging;

import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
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
    private final Tracer tracer;
    private final Propagator propagator;

    Outbox(JdbcClient jdbc, JsonMapper json, Clock clock, Tracer tracer, Propagator propagator) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** MANDATORY: outside a transaction there is nothing to tie the event to, so that's a bug and throws. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID publish(String type, Object payload) {
        UUID id = UUID.randomUUID();
        OffsetDateTime now = clock.instant().atOffset(ZoneOffset.UTC);
        jdbc.sql("""
                INSERT INTO outbox (id, type, payload, created_at, next_attempt_at, traceparent)
                VALUES (:id, :type, CAST(:payload AS jsonb), :now, :now, :traceparent)
                """)
                .param("id", id).param("type", type).param("payload", json.writeValueAsString(payload)).param("now", now).param("traceparent", traceparent())
                .update();
        return id;
    }

    /** The relay publishes later, from a job, so the current trace has to be saved with the event. */
    private String traceparent() {
        TraceContext current = tracer.currentTraceContext().context();
        if (current == null) return null;
        Map<String, String> headers = new HashMap<>();
        propagator.inject(current, headers, Map::put);
        return headers.get(OutboxRelay.TRACEPARENT);
    }
}
