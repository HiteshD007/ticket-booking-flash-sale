package com.cricket.messaging;

import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Publishes and finds out whether RabbitMQ really took the message; a plain send() returns before that is known. */
@Component
class EventSender {

    private final RabbitTemplate rabbit;

    EventSender(RabbitTemplate rabbit) {
        this.rabbit = rabbit;
    }

    /** Doesn't wait. Throws if RabbitMQ can't be reached. */
    CorrelationData send(String exchange, String routingKey, Message message) throws AmqpException {
        CorrelationData tracking = new CorrelationData();
        rabbit.send(exchange, routingKey, message, tracking);
        return tracking;
    }

    /** Empty = safely stored in a queue; otherwise the reason it isn't. */
    static Optional<String> awaitProblem(CorrelationData tracking, Duration timeout) {
        try {
            CorrelationData.Confirm confirm = tracking.getFuture().get(Math.max(0, timeout.toNanos()), TimeUnit.NANOSECONDS);
            // RabbitMQ also confirms a message that matches no queue, and then drops it. It returns it first.
            if (tracking.getReturned() != null) return Optional.of("no queue takes this event");
            return confirm.ack() ? Optional.empty() : Optional.of("refused by RabbitMQ: " + confirm.reason());
        } catch (TimeoutException e) {
            return Optional.of("no confirmation in time");
        } catch (ExecutionException e) {
            return Optional.of(e.getCause().toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.of("interrupted");
        }
    }
}
