package com.cricket.messaging;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** Outbox → RabbitMQ → consumer, with real commits. Test settings: retry after 200 ms, 3 attempts. */
@SpringBootTest(properties = {"messaging.relay.enabled=false", "messaging.retry-delay=200ms", "messaging.max-attempts=3",
        "spring.rabbitmq.publisher-confirm-type=correlated", "spring.rabbitmq.publisher-returns=true", "spring.rabbitmq.listener.simple.observation-enabled=true",
        "spring.config.import=classpath:observability.yaml", "spring.sql.init.mode=always"})
class MessagingTest {

    /** A minimal service. Its scan must not be what finds the library, so the beans come from the auto-configuration. */
    @SpringBootApplication(scanBasePackages = "none")
    static class TestApp {
        @Bean Clock clock() { return Clock.systemUTC(); }
        @Bean @ServiceConnection PostgreSQLContainer postgres() { return new PostgreSQLContainer("postgres:18"); }
        @Bean @ServiceConnection RabbitMQContainer rabbitmq() { return new RabbitMQContainer("rabbitmq:4.3-management"); }
    }

    record Ping(String text) { }

    private static final String QUEUE = "test.pings";
    private static final String TYPE = "test.ping";

    @Autowired Outbox outbox;
    @Autowired OutboxRelay relay;
    @Autowired EventConsumer consumer;
    @Autowired EventQueues queues;
    @Autowired RabbitTemplate rabbit;
    @Autowired SimpleRabbitListenerContainerFactory listenerFactory;   // the app's own settings
    @Autowired JdbcTemplate jdbc;
    @Autowired Tracer tracer;
    @Autowired MeterRegistry meters;
    @Autowired PlatformTransactionManager txManager;

    private RabbitAdmin admin;
    private SimpleMessageListenerContainer listener;

    @BeforeEach
    void declareQueues() {
        admin = new RabbitAdmin(rabbit);
        admin.declareExchange(queues.eventsExchange());
        Declarables d = queues.consumerQueue(QUEUE, TYPE);
        d.getDeclarablesByType(Queue.class).forEach(admin::declareQueue);
        d.getDeclarablesByType(Binding.class).forEach(admin::declareBinding);
    }

    @AfterEach
    void cleanUp() {
        if (listener != null) listener.destroy();
        for (String q : List.of(QUEUE, EventQueues.retry(QUEUE), EventQueues.dead(QUEUE))) admin.deleteQueue(q);
        jdbc.update("DELETE FROM outbox");
        jdbc.update("DELETE FROM processed_events");
    }

    @Test
    void savedEventReachesTheConsumer() {
        List<String> got = new CopyOnWriteArrayList<>();
        listen(p -> got.add(p.text()));
        publish("hello");
        assertThat(got).isEmpty();   // nothing leaves before the relay runs

        relay.sendBatch();

        await().untilAsserted(() -> assertThat(got).containsExactly("hello"));
        assertThat(unsent()).isZero();
    }

    /** The relay runs later and elsewhere, so the trace has to travel through the table. */
    @Test
    void theConsumerContinuesTheTraceOfTheRequest() {
        List<String> traces = new CopyOnWriteArrayList<>();
        listen(p -> traces.add(tracer.currentSpan().context().traceId()));
        Span request = tracer.nextSpan().name("request").start();
        try (var scope = tracer.withSpan(request)) {
            publish("traced");
        } finally {
            request.end();
        }
        relay.sendBatch();
        await().untilAsserted(() -> assertThat(traces).containsExactly(request.context().traceId()));
    }

    @Test
    void waitingEventsAreMeasured() {
        assertThat(meters.get("outbox.oldest.age").gauge().value()).isZero();
        publish("waits");
        jdbc.update("UPDATE outbox SET created_at = now() - interval '1 minute'");
        assertThat(meters.get("outbox.waiting").gauge().value()).isEqualTo(1);
        assertThat(meters.get("outbox.oldest.age").gauge().value()).isBetween(60.0, 70.0);
    }

    @Test
    void rolledBackChangeSendsNothing() {
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            outbox.publish(TYPE, new Ping("never happened"));
            s.setRollbackOnly();
        });
        assertThat(unsent()).isZero();
    }

    @Test
    void publishingOutsideATransactionIsABug() {
        assertThatThrownBy(() -> outbox.publish(TYPE, new Ping("x"))).isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void repeatedEventIsHandledOnce() {
        AtomicInteger handled = new AtomicInteger();
        UUID id = publish("once");
        relay.sendBatch();
        jdbc.update("UPDATE outbox SET sent_at = NULL");   // as if the relay crashed before its commit
        relay.sendBatch();
        await().untilAsserted(() -> assertThat(count(QUEUE)).isEqualTo(2));

        listen(p -> handled.incrementAndGet());

        await().untilAsserted(() -> assertThat(count(QUEUE)).isZero());
        await().during(Duration.ofMillis(500)).untilAsserted(() -> assertThat(handled).hasValue(1));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_events WHERE event_id = ?", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void failedMessageIsTriedAgainLater() {
        AtomicInteger tries = new AtomicInteger();
        listen(p -> {
            if (tries.incrementAndGet() < 3) throw new IllegalStateException("database is down");
        });
        publish("flaky");
        relay.sendBatch();

        await().untilAsserted(() -> assertThat(processed()).isEqualTo(1));
        assertThat(tries).hasValue(3);
        assertThat(count(EventQueues.dead(QUEUE))).isZero();
    }

    @Test
    void afterTheLastTryItGoesToTheDeadLetterQueue() {
        AtomicInteger tries = new AtomicInteger();
        listen(p -> {
            tries.incrementAndGet();
            throw new IllegalStateException("always broken");
        });
        UUID id = publish("poison");
        relay.sendBatch();

        Message dead = rabbit.receive(EventQueues.dead(QUEUE), 10_000);
        assertThat(dead).isNotNull();
        assertThat(dead.getMessageProperties().getMessageId()).isEqualTo(id.toString());
        assertThat(dead.getMessageProperties().<String>getHeader("x-error")).contains("always broken");
        assertThat(tries).hasValue(3);
        assertThat(processed()).isZero();   // rolled back with the handler, so a replay isn't mistaken for a repeat
    }

    @Test
    void unreadableMessageGoesStraightToTheDeadLetterQueue() {
        AtomicInteger handled = new AtomicInteger();
        listen(p -> handled.incrementAndGet());
        rabbit.send(EventQueues.EXCHANGE, TYPE, MessageBuilder.withBody("not json".getBytes(StandardCharsets.UTF_8))
                .setMessageId(UUID.randomUUID().toString()).build());

        assertThat(rabbit.receive(EventQueues.dead(QUEUE), 10_000)).isNotNull();
        assertThat(handled).hasValue(0);
    }

    @Test
    void eventNobodyListensToWaitsWithoutBlockingOthers() {
        List<String> got = new CopyOnWriteArrayList<>();
        listen(p -> got.add(p.text()));
        new TransactionTemplate(txManager).executeWithoutResult(s -> outbox.publish("test.nobody", new Ping("lost?")));
        publish("fine");

        relay.sendBatch();

        await().untilAsserted(() -> assertThat(got).containsExactly("fine"));
        assertThat(unsent()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT attempts FROM outbox WHERE sent_at IS NULL", Integer.class)).isEqualTo(1);
    }

    private UUID publish(String text) {
        return new TransactionTemplate(txManager).execute(s -> outbox.publish(TYPE, new Ping(text)));
    }

    private void listen(Consumer<Ping> handler) {
        listener = listenerFactory.createListenerContainer();
        listener.setQueueNames(QUEUE);
        listener.setMessageListener(m -> consumer.process(QUEUE, m, Ping.class, handler));
        listener.afterPropertiesSet();
        listener.start();
    }

    private int unsent() { return jdbc.queryForObject("SELECT count(*) FROM outbox WHERE sent_at IS NULL", Integer.class); }
    private int processed() { return jdbc.queryForObject("SELECT count(*) FROM processed_events", Integer.class); }
    private long count(String queue) { return admin.getQueueInfo(queue).getMessageCount(); }
}
