package com.cricket.ticketing.booking.service;

import com.cricket.messaging.EventConsumer;
import com.cricket.messaging.EventQueues;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class PaymentCapturedListener {

    static final String QUEUE = "main-service.payment-captured";

    private final EventConsumer consumer;
    private final BookingWriter writer;

    PaymentCapturedListener(EventConsumer consumer, BookingWriter writer) {
        this.consumer = consumer;
        this.writer = writer;
    }

    @Bean
    static Declarables paymentCapturedQueue(EventQueues queues) {
        return queues.consumerQueue(QUEUE, "payment.captured");
    }

    @RabbitListener(queues = QUEUE)
    void on(Message message) {
        consumer.process(QUEUE, message, PaymentCaptured.class, writer::paymentCaptured);
    }
}
