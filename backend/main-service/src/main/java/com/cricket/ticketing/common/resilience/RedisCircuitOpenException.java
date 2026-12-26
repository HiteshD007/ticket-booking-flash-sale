package com.cricket.ticketing.common.resilience;

import org.springframework.dao.DataAccessResourceFailureException;

/** The command was never sent. Any other Redis failure leaves open whether it ran. */
public class RedisCircuitOpenException extends DataAccessResourceFailureException {

    public RedisCircuitOpenException() { super("Not asking Redis: circuit breaker open"); }
}
