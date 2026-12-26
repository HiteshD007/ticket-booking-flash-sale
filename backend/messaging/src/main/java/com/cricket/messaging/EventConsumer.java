package com.cricket.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * What every @RabbitListener does around its own work: skip repeats, retry later, give up into the dead-letter queue.
 * RabbitMQ removes a message only when the listener returns normally.
 */
@Component
public class EventConsumer {

    private static final Logger log = LoggerFactory.getLogger(EventConsumer.class);

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final EventSender sender;
    private final MessagingProperties props;
    private final JsonMapper json;
    private final Clock clock;

    EventConsumer(JdbcClient jdbc, PlatformTransactionManager txManager, EventSender sender, MessagingProperties props,
                  JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.sender = sender;
        this.props = props;
        this.json = json;
        this.clock = clock;
    }

    /**
     * The handler runs in the same transaction as the "already processed" row, so its DB changes happen exactly
     * once. Anything outside the DB (an SMS, a call to the payment gateway) can still repeat and needs its own key.
     */
    public <T> void process(String queue, Message message, Class<T> payloadType, Consumer<T> handler) {
        UUID eventId;
        T payload;
        try {
            eventId = UUID.fromString(message.getMessageProperties().getMessageId());
            payload = json.readValue(message.getBody(), payloadType);
        } catch (JacksonException | IllegalArgumentException | NullPointerException e) {
            giveUp(queue, message, "unreadable: " + e);   // trying again can't help
            return;
        }

        try {
            tx.executeWithoutResult(status -> {
                if (firstTime(queue, eventId)) {
                    handler.accept(payload);
                } else {
                    log.info("{}: event {} was already processed, skipped", queue, eventId);
                }
            });
        } catch (RuntimeException e) {
            long attempt = failedAttempts(queue, message) + 1;
            if (attempt >= props.maxAttempts()) {
                log.error("{}: event {} failed {} times", queue, eventId, attempt, e);
                giveUp(queue, message, e.toString());
                return;
            }
            log.warn("{}: event {} failed (try {} of {}), next in {}: {}", queue, eventId, attempt, props.maxAttempts(),
                    props.retryDelay(), e.toString());
            throw new AmqpRejectAndDontRequeueException("retry later", e);   // → queue.retry
        }
    }

    /** A parallel repeat waits here for the first one's commit, then finds the row. */
    private boolean firstTime(String queue, UUID eventId) {
        return jdbc.sql("""
                INSERT INTO processed_events (queue, event_id, processed_at) VALUES (:queue, :id, :now)
                ON CONFLICT DO NOTHING
                """)
                .param("queue", queue).param("id", eventId).param("now", clock.instant().atOffset(ZoneOffset.UTC))
                .update() == 1;
    }

    /** RabbitMQ counts in the x-death header how often a message left each queue unprocessed. */
    private static long failedAttempts(String queue, Message message) {
        List<Map<String, ?>> deaths = message.getMessageProperties().getXDeathHeader();
        if (deaths == null) return 0;
        return deaths.stream()
                .filter(d -> queue.equals(String.valueOf(d.get("queue"))))
                .mapToLong(d -> d.get("count") instanceof Number n ? n.longValue() : 0)
                .sum();
    }

    private void giveUp(String queue, Message message, String reason) {
        // Without the old x-death header, so a message moved back by hand gets a full set of tries.
        Message dead = MessageBuilder.fromMessage(message).removeHeader("x-death").setHeader("x-error", reason).build();
        String problem;
        try {
            problem = EventSender.awaitProblem(sender.send("", EventQueues.dead(queue), dead), props.confirmTimeout()).orElse(null);
        } catch (AmqpException e) {
            problem = e.toString();
        }
        if (problem != null) {   // never drop it: another round through the retry queue instead
            throw new AmqpRejectAndDontRequeueException("Couldn't dead-letter the message: " + problem);
        }
        log.error("{}: message {} moved to {}: {}", queue, message.getMessageProperties().getMessageId(), EventQueues.dead(queue), reason);
    }
}
