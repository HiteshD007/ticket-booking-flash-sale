package com.cricket.ticketing.common.replica;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Runs outside @Transactional (lowest precedence), so the choice is made before the transaction takes its connection. */
@Aspect
@Component
@Order(1)
class FromReplicaAspect {

    private static final Logger log = LoggerFactory.getLogger(FromReplicaAspect.class);

    private final Replica replica;

    FromReplicaAspect(Replica replica) {
        this.replica = replica;
    }

    @Around("@annotation(FromReplica)")
    Object read(ProceedingJoinPoint call) throws Throwable {
        if (!replica.usable() || TransactionSynchronizationManager.isActualTransactionActive()) return call.proceed();
        try {
            return replica.reading(call::proceed);
        } catch (RuntimeException e) {
            // Once more on the primary, whatever it was: the replica died, it cancelled the query to keep up, or
            // "not found" because the row is brand new. A real error simply happens again. Safe, since it only reads.
            log.debug("Replica read failed, asking the primary: {}", e.toString());
            return call.proceed();
        }
    }
}
