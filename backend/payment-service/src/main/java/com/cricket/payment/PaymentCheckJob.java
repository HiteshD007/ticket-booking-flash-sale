package com.cricket.payment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Reconciliation: finishes payments whose webhook got lost, and makes the refunds. Refunds run from here and not in
 * the RabbitMQ listener, because the payments row can wait as long as it takes; a message would end up in the
 * dead-letter queue after a few minutes of gateway trouble, and somebody's money with it.
 */
@Component
@ConditionalOnProperty(name = "payment.check-job.enabled", havingValue = "true", matchIfMissing = true)
class PaymentCheckJob {

    private static final Logger log = LoggerFactory.getLogger(PaymentCheckJob.class);

    private final PaymentStore store;
    private final PaymentService service;

    PaymentCheckJob(PaymentStore store, PaymentService service) {
        this.store = store;
        this.service = service;
    }

    @Scheduled(fixedDelayString = "${payment.check-job.interval-ms:2000}")
    void run() {
        for (UUID id : store.claimDue(20)) {
            try {
                service.check(id);
            } catch (RuntimeException e) {   // one bad payment mustn't stop the others
                log.warn("Payment {}: check failed, will try again: {}", id, e.toString());
            }
        }
    }
}
