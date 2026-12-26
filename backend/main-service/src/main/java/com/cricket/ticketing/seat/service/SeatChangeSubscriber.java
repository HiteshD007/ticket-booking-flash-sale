package com.cricket.ticketing.seat.service;

import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs on every instance, including the one that published: that's how a hold made on instance A reaches the
 * browsers connected to instance B.
 */
@Component
public class SeatChangeSubscriber implements MessageListener {

    private final SeatStatusCache cache;
    private final SeatUpdateBroadcaster broadcaster;
    private final JsonMapper json;

    public SeatChangeSubscriber(SeatStatusCache cache, SeatUpdateBroadcaster broadcaster, JsonMapper json) {
        this.cache = cache;
        this.broadcaster = broadcaster;
        this.json = json;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        SeatChange change = json.readValue(message.getBody(), SeatChange.class);
        cache.apply(change);          // first: a browser that reloads because of the update must not get the old status
        broadcaster.enqueue(change);
    }
}
