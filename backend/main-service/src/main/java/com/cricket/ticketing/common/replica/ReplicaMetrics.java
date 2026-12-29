package com.cricket.ticketing.common.replica;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.stereotype.Component;

/** Usable = reachable and at most `replica.max-lag` behind (see ReplicaMonitor). */
@Component
class ReplicaMetrics implements MeterBinder {

    private final Replica replica;

    ReplicaMetrics(Replica replica) { this.replica = replica; }

    @Override
    public void bindTo(MeterRegistry registry) {
        if (!replica.exists()) return;
        Gauge.builder("replica.usable", replica, r -> r.usable() ? 1 : 0)
                .description("0 = the primary answers everything").register(registry);
    }
}
