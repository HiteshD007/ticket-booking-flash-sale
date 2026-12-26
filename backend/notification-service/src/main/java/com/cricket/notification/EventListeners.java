package com.cricket.notification;

import com.cricket.messaging.EventConsumer;
import com.cricket.messaging.EventQueues;
import com.cricket.notification.Messages.BookingConfirmed;
import com.cricket.notification.Messages.PaymentRefunded;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class EventListeners {

    static final String CONFIRMED = "notification-service.booking-confirmed";
    static final String REFUNDED = "notification-service.payment-refunded";

    private final EventConsumer consumer;
    private final NotificationSender sender;

    EventListeners(EventConsumer consumer, NotificationSender sender) {
        this.consumer = consumer;
        this.sender = sender;
    }

    @Bean
    static Declarables bookingConfirmedQueue(EventQueues queues) { return queues.consumerQueue(CONFIRMED, "booking.confirmed"); }

    @Bean
    static Declarables paymentRefundedQueue(EventQueues queues) { return queues.consumerQueue(REFUNDED, "payment.refunded"); }

    @RabbitListener(queues = CONFIRMED)
    void bookingConfirmed(Message message) {
        consumer.process(CONFIRMED, message, BookingConfirmed.class,
                b -> sender.send(b.userId(), "ticket-" + b.bookingId(), Messages.ticket(b)));
    }

    @RabbitListener(queues = REFUNDED)
    void paymentRefunded(Message message) {
        consumer.process(REFUNDED, message, PaymentRefunded.class,
                r -> sender.send(r.userId(), "refund-" + r.paymentId(), Messages.refund(r)));
    }
}
