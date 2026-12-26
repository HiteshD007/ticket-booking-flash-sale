package com.cricket.messaging;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the relay. Polling twice a second costs one indexed query on an almost empty index; LISTEN/NOTIFY or
 * reading the database log (Debezium) would be faster, but are more to run.
 */
@Component
@ConditionalOnProperty(name = "messaging.relay.enabled", havingValue = "true", matchIfMissing = true)
class OutboxJob {

    private final OutboxRelay relay;

    OutboxJob(OutboxRelay relay) {
        this.relay = relay;
    }

    @Scheduled(fixedDelayString = "${messaging.relay.interval-ms:500}")
    void send() {
        while (relay.sendBatch()) { /* a full batch went out: there may be more */ }
    }

    @Scheduled(cron = "0 30 4 * * *")
    void cleanUp() {
        relay.deleteOld();
    }
}
