package com.cricket.ticketing.seat.config;

import com.cricket.ticketing.seat.service.SeatChangePublisher;
import com.cricket.ticketing.seat.service.SeatChangeSubscriber;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
class SeatEventsConfig {

    /** Keeps one dedicated connection open: a subscribed Redis connection can't run normal commands. */
    @Bean
    SeatChangeListenerContainer seatChangeListener(RedisConnectionFactory connections, SeatChangeSubscriber subscriber) {
        var container = new SeatChangeListenerContainer();
        container.setConnectionFactory(connections);
        container.addMessageListener(subscriber, ChannelTopic.of(SeatChangePublisher.CHANNEL));
        return container;
    }

    /**
     * The stock container reconnects after a drop, but if Redis is down when the app STARTS it throws and the
     * whole app refuses to boot. Browsing must work without Redis (D-014), so a failed start is retried instead.
     */
    static class SeatChangeListenerContainer extends RedisMessageListenerContainer {

        private static final Logger log = LoggerFactory.getLogger(SeatChangeListenerContainer.class);

        @Override
        public void start() {
            try {
                super.start();
            } catch (RuntimeException e) {
                log.warn("Can't subscribe to seat changes yet, will retry: {}", e.toString());
                stop();   // back to "not running", so the retry below really starts it again
            }
        }

        @Scheduled(initialDelay = 5_000, fixedDelay = 5_000)
        void retryStart() {
            if (!isRunning()) start();
        }
    }
}
