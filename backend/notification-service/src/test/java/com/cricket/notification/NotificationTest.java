package com.cricket.notification;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

@SpringBootTest(properties = {"messaging.relay.enabled=false", "messaging.retry-delay=200ms"})
@Import(NotificationTest.Containers.class)
class NotificationTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class Containers {
        @Bean @ServiceConnection PostgreSQLContainer postgres() { return new PostgreSQLContainer("postgres:18"); }
        @Bean @ServiceConnection RabbitMQContainer rabbitmq() { return new RabbitMQContainer("rabbitmq:4.3-management"); }
    }

    @Autowired RabbitTemplate rabbit;
    @MockitoBean NotificationSender sender;

    final UUID user = UUID.randomUUID();
    final UUID booking = UUID.randomUUID();

    @Test
    void ticketHasEverythingAndARepeatedEventSendsItOnce() {
        Message event = confirmed();
        rabbit.send("ticketing.events", "booking.confirmed", event);
        rabbit.send("ticketing.events", "booking.confirmed", event);
        verify(sender, after(2000).times(1)).send(eq(user), eq("ticket-" + booking), argThat(t ->
                t.contains("India vs Australia") && t.contains("Test Ground, Thu 1 Jan 2026, 7:30 PM IST")
                        && t.contains("North, block NA, row A, seat 12") && t.contains("Rs 1500.00")));
    }

    @Test
    void failedSendIsTriedAgain() {
        doThrow(new IllegalStateException("provider down")).doNothing().when(sender).send(any(), any(), any());
        rabbit.send("ticketing.events", "booking.confirmed", confirmed());
        verify(sender, timeout(5000).times(2)).send(eq(user), any(), any());
    }

    @Test
    void refundIsAnnounced() {
        UUID payment = UUID.randomUUID();
        rabbit.send("ticketing.events", "payment.refunded", message("{\"paymentId\":\"%s\",\"bookingId\":\"%s\",\"userId\":\"%s\",\"amount\":1500.00}"
                .formatted(payment, booking, user)));
        verify(sender, timeout(5000)).send(eq(user), eq("refund-" + payment), argThat(t -> t.contains("Rs 1500.00")));
    }

    private Message confirmed() {
        return message("""
                {"bookingId":"%s","userId":"%s","match":"India vs Australia","venue":"Test Ground","startsAt":"2026-01-01T14:00:00Z",
                 "seats":["North, block NA, row A, seat 12"],"totalAmount":1500.00,"somethingNew":"ignored"}""".formatted(booking, user));
    }

    private static Message message(String json) {
        return MessageBuilder.withBody(json.getBytes()).setMessageId(UUID.randomUUID().toString()).build();
    }
}
