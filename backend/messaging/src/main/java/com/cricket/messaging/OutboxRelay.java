package com.cricket.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageBuilderSupport;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Moves events from the outbox to RabbitMQ. A crash after publishing but before the commit sends them again
 * (at-least-once), so consumers skip repeats. Order isn't guaranteed: instances work in parallel.
 */
@Component
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int MAX_BACKOFF_SECONDS = 300;
    static final String TRACEPARENT = "traceparent";   // header name from the W3C standard; the listener looks for it

    record Event(UUID id, String type, String payload, int attempts, OffsetDateTime createdAt, String traceparent) { }

    private final JdbcClient jdbc;
    private final EventSender sender;
    private final MessagingProperties props;
    private final Clock clock;
    private volatile boolean brokerDown;   // log the outage once, not twice a second

    OutboxRelay(JdbcClient jdbc, EventSender sender, MessagingProperties props, Clock clock) {
        this.jdbc = jdbc;
        this.sender = sender;
        this.props = props;
        this.clock = clock;
    }

    /**
     * Returns true if there is probably more to send right away.
     * The row locks are held while RabbitMQ answers. SKIP LOCKED lets other instances take different rows, and
     * a crash frees them at once; a "claimed" column would need its own timeout.
     */
    @Transactional
    boolean sendBatch() {
        List<Event> events = jdbc.sql("""
                SELECT id, type, payload::text AS payload, attempts, created_at, traceparent FROM outbox
                WHERE sent_at IS NULL AND next_attempt_at <= :now
                ORDER BY next_attempt_at LIMIT :limit FOR UPDATE SKIP LOCKED
                """).param("now", now()).param("limit", props.batchSize()).query(Event.class).list();

        // Publish all, then wait once: one round trip per batch instead of one per event.
        Map<Event, CorrelationData> published = new LinkedHashMap<>();
        for (Event event : events) {
            try {
                published.put(event, sender.send(EventQueues.EXCHANGE, event.type(), toMessage(event)));
            } catch (AmqpException e) {
                if (!brokerDown) log.warn("RabbitMQ unreachable, events wait in the outbox: {}", e.toString());
                brokerDown = true;
                break;   // the rest stays unsent and is tried on the next run, without a penalty
            }
        }

        long deadline = System.nanoTime() + props.confirmTimeout().toNanos();
        int sent = 0;
        for (var entry : published.entrySet()) {
            Optional<String> problem = EventSender.awaitProblem(entry.getValue(), Duration.ofNanos(deadline - System.nanoTime()));
            if (problem.isEmpty()) {
                markSent(entry.getKey());
                sent++;
            } else {
                postpone(entry.getKey(), problem.get());
            }
        }
        if (sent > 0 && brokerDown && published.size() == events.size()) {
            log.info("RabbitMQ is back, sending the waiting events");
            brokerDown = false;
        }
        return sent == props.batchSize();
    }

    /** Rows are kept a while for debugging, then removed. */
    @Transactional
    void deleteOld() {
        Instant now = clock.instant();
        int events = jdbc.sql("DELETE FROM outbox WHERE sent_at < :before")
                .param("before", now.minus(Duration.ofDays(7)).atOffset(ZoneOffset.UTC)).update();
        // Longer: a message replayed from a dead-letter queue after this would no longer be recognised as a repeat.
        int processed = jdbc.sql("DELETE FROM processed_events WHERE processed_at < :before")
                .param("before", now.minus(Duration.ofDays(30)).atOffset(ZoneOffset.UTC)).update();
        log.info("Removed {} sent and {} processed events", events, processed);
    }

    private void markSent(Event event) {
        jdbc.sql("UPDATE outbox SET sent_at = :now, attempts = attempts + 1 WHERE id = :id")
                .param("now", now()).param("id", event.id()).update();
    }

    private void postpone(Event event, String problem) {
        int seconds = Math.min(MAX_BACKOFF_SECONDS, 1 << Math.min(event.attempts(), 10));   // 1, 2, 4 … 300 s
        log.warn("Event {} ({}) not sent, next try in {} s: {}", event.id(), event.type(), seconds, problem);
        jdbc.sql("UPDATE outbox SET attempts = attempts + 1, next_attempt_at = :next WHERE id = :id")
                .param("next", now().plusSeconds(seconds)).param("id", event.id()).update();
    }

    private static Message toMessage(Event event) {
        // Plain JSON plus a type name, not a Java class name: producer and consumer share no classes.
        MessageBuilderSupport<Message> message = MessageBuilder.withBody(event.payload().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setMessageId(event.id().toString())
                .setType(event.type())
                .setTimestamp(java.util.Date.from(event.createdAt().toInstant()))
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        if (event.traceparent() != null) message.setHeader(TRACEPARENT, event.traceparent());
        return message.build();
    }

    private OffsetDateTime now() { return clock.instant().atOffset(ZoneOffset.UTC); }
}
