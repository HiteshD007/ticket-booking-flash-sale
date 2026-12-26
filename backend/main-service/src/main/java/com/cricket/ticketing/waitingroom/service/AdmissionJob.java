package com.cricket.ticketing.waitingroom.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Lets the next people in, once a second. */
@Component
@ConditionalOnProperty(name = "waiting-room.admission-job.enabled", havingValue = "true", matchIfMissing = true)
class AdmissionJob {

    private static final Logger log = LoggerFactory.getLogger(AdmissionJob.class);

    private final WaitingRoomService service;
    private boolean failing;   // log an outage once, not every second

    AdmissionJob(WaitingRoomService service) {
        this.service = service;
    }

    @Scheduled(fixedDelayString = "${waiting-room.admission-job.interval-ms:1000}")
    void run() {
        try {
            service.admitAll();
            failing = false;
        } catch (DataAccessException e) {
            if (!failing) log.warn("Nobody can be let in right now: {}", e.toString());
            failing = true;
        }
    }
}
