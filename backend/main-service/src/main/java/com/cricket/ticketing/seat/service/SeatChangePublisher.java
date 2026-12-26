package com.cricket.ticketing.seat.service;

import com.cricket.ticketing.common.tx.TxCallbacks;
import com.cricket.ticketing.seat.entity.MatchSeatEntity.Status;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.Collection;
import java.util.UUID;

/**
 * Announces seat changes to every app instance over Redis Pub/Sub. Fire and forget: a message sent while
 * a subscriber is disconnected is lost, and two changes to one seat milliseconds apart can arrive in the
 * wrong order. Fine here, because receivers also re-read the real state every second (SeatStatusCache).
 */
@Component
public class SeatChangePublisher {

    public static final String CHANNEL = "seat-changes";

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public SeatChangePublisher(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    /** Call only once the change is final, i.e. from an after-commit callback. */
    void publish(UUID matchId, Status status, Collection<Integer> seatIndexes) {
        if (seatIndexes.isEmpty()) return;
        redis.convertAndSend(CHANNEL, json.writeValueAsString(new SeatChange(matchId, status, seatIndexes)));
    }

    void publishAfterCommit(UUID matchId, Status status, Collection<Integer> seatIndexes) {
        TxCallbacks.afterCommit("Publishing seat changes", () -> publish(matchId, status, seatIndexes));
    }
}
