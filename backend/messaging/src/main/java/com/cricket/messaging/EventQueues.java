package com.cricket.messaging;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

/**
 * All events go to one topic exchange; each consumer owns its queues and picks event types.
 *
 *   exchange ──► queue ──(failed)──► queue.retry ──(after retryDelay)──► queue
 *                  └──(maxAttempts, or unreadable)──► queue.dead   (kept until somebody looks)
 *
 * The delay sits in a queue rather than in the consumer (Spring's in-memory retry), so a waiting message
 * doesn't block the ones behind it and survives a restart.
 */
@Configuration(proxyBeanMethods = false)
public class EventQueues {

    public static final String EXCHANGE = "ticketing.events";
    private static final String DEFAULT_EXCHANGE = "";   // routes straight to the queue named by the routing key

    private final MessagingProperties props;

    EventQueues(MessagingProperties props) {
        this.props = props;
    }

    @Bean
    TopicExchange eventsExchange() {
        return new TopicExchange(EXCHANGE);
    }

    static String retry(String queue) { return queue + ".retry"; }
    static String dead(String queue) { return queue + ".dead"; }

    /** Expose the result as a @Bean and Spring creates everything on RabbitMQ. Queue name: `<service>.<purpose>`. */
    public Declarables consumerQueue(String queue, String... eventTypes) {
        List<Declarable> all = new ArrayList<>(List.of(
                deadLettersTo(QueueBuilder.durable(queue), retry(queue)).build(),
                deadLettersTo(QueueBuilder.durable(retry(queue)), queue).ttl((int) props.retryDelay().toMillis()).build(),
                QueueBuilder.durable(dead(queue)).quorum().build()));
        for (String type : eventTypes) {
            all.add(new Binding(queue, Binding.DestinationType.QUEUE, EXCHANGE, type, null));
        }
        return new Declarables(all);
    }

    /**
     * Quorum queues: replicated on a cluster, and the only type that can move messages between queues without
     * a window for losing them (at-least-once, which requires reject-publish).
     */
    private static QueueBuilder deadLettersTo(QueueBuilder builder, String target) {
        return builder.quorum()
                .deadLetterExchange(DEFAULT_EXCHANGE)
                .deadLetterRoutingKey(target)
                .overflow(QueueBuilder.Overflow.rejectPublish)
                .withArgument("x-dead-letter-strategy", "at-least-once");
    }
}
