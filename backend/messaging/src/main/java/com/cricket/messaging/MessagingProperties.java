package com.cricket.messaging;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param batchSize      outbox rows per relay transaction
 * @param confirmTimeout how long the relay waits for RabbitMQ to confirm a batch
 * @param retryDelay     wait before a failed message is tried again
 * @param maxAttempts    tries before a message goes to the dead-letter queue. 5 s × 24 ≈ 2 minutes of outage
 */
@ConfigurationProperties("messaging")
public record MessagingProperties(
        @DefaultValue("100") int batchSize,
        @DefaultValue("5s") Duration confirmTimeout,
        @DefaultValue("5s") Duration retryDelay,
        @DefaultValue("24") int maxAttempts) {
}
