package com.cricket.ticketing.seat.service;

import com.cricket.ticketing.seat.entity.MatchSeatEntity.Status;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sends seat changes to the browsers viewing a match on THIS instance (Redis Pub/Sub covers the others).
 *
 * Changes are collected and sent at most once per match every 200 ms. In a sale rush, 500 holds a second to
 * 10,000 viewers would be 5 million messages a second; combined, it's 50,000. Nobody notices 200 ms.
 */
@Component
public class SeatUpdateBroadcaster {

    /** Message to the browser: status → seat indexes. Empty = heartbeat. */
    record SeatUpdate(Map<Status, List<Integer>> seats) { }

    private final Map<UUID, Map<String, SeatViewer>> viewersByMatch = new ConcurrentHashMap<>();
    private final Map<UUID, Map<Integer, Status>> pending = new ConcurrentHashMap<>();
    private final JsonMapper json;
    private final Duration heartbeat;

    public SeatUpdateBroadcaster(JsonMapper json, @Value("${seat-updates.heartbeat:25s}") Duration heartbeat) {
        this.json = json;
        this.heartbeat = heartbeat;
    }

    public void join(UUID matchId, WebSocketSession session) {
        SeatViewer viewer = new SeatViewer(session, heartbeat);
        viewersByMatch.compute(matchId, (id, viewers) -> {   // atomic with leave() removing an empty group
            Map<String, SeatViewer> group = viewers != null ? viewers : new ConcurrentHashMap<>();
            group.put(session.getId(), viewer);
            return group;
        });
        viewer.start();
    }

    public void leave(UUID matchId, WebSocketSession session) {
        viewersByMatch.computeIfPresent(matchId, (id, viewers) -> {
            SeatViewer viewer = viewers.remove(session.getId());
            if (viewer != null) viewer.stop(CloseStatus.NORMAL);
            return viewers.isEmpty() ? null : viewers;
        });
    }

    public void pong(UUID matchId, WebSocketSession session) {
        SeatViewer viewer = viewersByMatch.getOrDefault(matchId, Map.of()).get(session.getId());
        if (viewer != null) viewer.onPong();
    }

    int viewerCount(UUID matchId) { return viewersByMatch.getOrDefault(matchId, Map.of()).size(); }

    void enqueue(SeatChange change) {
        if (!viewersByMatch.containsKey(change.matchId())) return;   // nobody here is watching this match
        pending.compute(change.matchId(), (id, seats) -> {
            Map<Integer, Status> latest = seats != null ? seats : new HashMap<>();
            change.seatIndexes().forEach(i -> latest.put(i, change.status()));   // held then released → only "released" is sent
            return latest;
        });
    }

    @Scheduled(fixedDelay = 200)
    void flush() {
        for (UUID matchId : pending.keySet()) {
            Map<Integer, Status> latest = pending.remove(matchId);
            Map<String, SeatViewer> viewers = viewersByMatch.get(matchId);
            if (latest == null || viewers == null) continue;

            Map<Status, List<Integer>> seats = new EnumMap<>(Status.class);
            latest.forEach((seat, status) -> seats.computeIfAbsent(status, s -> new ArrayList<>()).add(seat));
            TextMessage message = new TextMessage(json.writeValueAsString(new SeatUpdate(seats)));   // once, not per viewer
            viewers.values().forEach(v -> v.send(message));
        }
    }
}
