package com.cricket.ticketing.seat.service;

import com.cricket.ticketing.seat.entity.MatchSeatEntity.Status;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

class SeatUpdateBroadcasterTest {

    static final UUID MATCH = UUID.randomUUID();
    final SeatUpdateBroadcaster broadcaster = new SeatUpdateBroadcaster(JsonMapper.builder().build(), Duration.ofSeconds(30));

    @Test
    void changesAreCombinedAndTheLatestStatusWins() throws Exception {
        WebSocketSession viewer = session("a");
        broadcaster.join(MATCH, viewer);
        broadcaster.enqueue(new SeatChange(MATCH, Status.HELD, List.of(42, 43)));
        broadcaster.enqueue(new SeatChange(MATCH, Status.AVAILABLE, List.of(42)));
        broadcaster.enqueue(new SeatChange(UUID.randomUUID(), Status.BOOKED, List.of(1)));   // another match
        broadcaster.flush();
        broadcaster.flush();   // nothing new: nothing sent

        verify(viewer, timeout(2000)).sendMessage(new TextMessage("{\"seats\":{\"AVAILABLE\":[42],\"HELD\":[43]}}"));
        verify(viewer, after(100).times(1)).sendMessage(any());
    }

    @Test
    void aSlowViewerIsDroppedAndNeverDelaysTheOthers() throws Exception {
        CountDownLatch never = new CountDownLatch(1);
        WebSocketSession slow = session("slow"), fast = session("fast");
        doAnswer(i -> { never.await(); return null; }).when(slow).sendMessage(any());
        broadcaster.join(MATCH, slow);
        broadcaster.join(MATCH, fast);

        for (int i = 0; i < SeatViewer.OUTBOX_SIZE + 5; i++) {
            broadcaster.enqueue(new SeatChange(MATCH, Status.HELD, List.of(i)));
            broadcaster.flush();
            verify(fast, timeout(2000).times(i + 1)).sendMessage(any());
        }
        verify(slow, timeout(2000)).close(argThat(s -> "Reading too slowly".equals(s.getReason())));
        verify(fast, never()).close(any());
    }

    @Test
    void aViewerThatStopsAnsweringPingsIsDropped() throws Exception {
        var quick = new SeatUpdateBroadcaster(JsonMapper.builder().build(), Duration.ofMillis(50));
        WebSocketSession dead = session("dead");
        quick.join(MATCH, dead);
        verify(dead, timeout(2000)).close(argThat(s -> "No heartbeat".equals(s.getReason())));
    }

    private static WebSocketSession session(String id) {
        WebSocketSession s = mock(WebSocketSession.class);
        when(s.getId()).thenReturn(id);
        when(s.isOpen()).thenReturn(true);
        return s;
    }
}
