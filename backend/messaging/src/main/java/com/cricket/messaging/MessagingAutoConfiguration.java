package com.cricket.messaging;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Switches the library on in every service that has it as a dependency. A service's component scan only covers its
 * own package, so Spring finds this class through META-INF/spring/…AutoConfiguration.imports, like Boot's starters.
 *
 * The service provides: a Clock bean, the outbox and processed_events tables (in its own migrations, since every
 * service owns its schema), tracing (the observability library), and spring.rabbitmq.* with publisher-confirm-type and publisher-returns.
 */
@AutoConfiguration
@EnableScheduling
@EnableConfigurationProperties(MessagingProperties.class)
@Import({EventQueues.class, Outbox.class, EventSender.class, OutboxRelay.class, OutboxJob.class, EventConsumer.class, OutboxMetrics.class})
class MessagingAutoConfiguration {
}
