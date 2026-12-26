package com.cricket.payment;

import com.cricket.messaging.EventConsumer;
import com.cricket.messaging.EventQueues;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.UUID;

/** Saga, undo step: main-service couldn't use the payment, so the money goes back. */
@Configuration(proxyBeanMethods = false)
class BookingRejectedListener {

    record BookingRejected(UUID paymentId, String reason) { }

    static final String QUEUE = "payment-service.booking-rejected";

    private final EventConsumer consumer;
    private final PaymentStore store;

    BookingRejectedListener(EventConsumer consumer, PaymentStore store) {
        this.consumer = consumer;
        this.store = store;
    }

    @Bean
    static Declarables bookingRejectedQueue(EventQueues queues) {
        return queues.consumerQueue(QUEUE, "booking.rejected");
    }

    @RabbitListener(queues = QUEUE)
    void on(Message message) {
        consumer.process(QUEUE, message, BookingRejected.class, e -> store.requestRefund(e.paymentId(), e.reason()));
    }
}
