package com.cricket.messaging;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Events RabbitMQ doesn't have yet. Asked from the database whenever Prometheus collects, so all instances of a service
 * report the same number: use max(), not sum().
 */
@Component
class OutboxMetrics implements MeterBinder {

    private final JdbcClient jdbc;

    OutboxMetrics(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("outbox.waiting", this, m -> m.number("SELECT count(*) FROM outbox WHERE sent_at IS NULL"))
                .description("Events waiting for RabbitMQ").register(registry);
        // The age says more than the count: 1,000 events in one second are normal, one event that waits a minute isn't.
        Gauge.builder("outbox.oldest.age", this, m -> m.number(
                "SELECT coalesce(extract(epoch FROM now() - min(created_at)), 0) FROM outbox WHERE sent_at IS NULL"))
                .description("Age of the oldest waiting event").baseUnit("seconds").register(registry);
    }

    private double number(String sql) { return jdbc.sql(sql).query(Double.class).single(); }
}
