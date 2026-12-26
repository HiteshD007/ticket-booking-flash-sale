package com.cricket.ticketing;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A real server and a real socket: MockMvc can't do the upgrade. Costs a second app context. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"booking.expiry-job.enabled=false", "seat-updates.heartbeat=1s"})
@Import(TestcontainersConfiguration.class)
class SeatUpdatesSocketTest {

    @LocalServerPort int port;
    @Autowired StringRedisTemplate redis;

    /** Published straight to Redis, as another app instance would do. */
    @Test
    void aChangeFromAnotherInstanceReachesTheBrowser() throws Exception {
        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        WebSocket socket = connect(IntegrationTest.SEED_MATCH, received);
        next(received, "{}");   // a heartbeat: now the server knows this viewer. Before that, a change would be dropped
        redis.convertAndSend("seat-changes", "{\"matchId\":\"" + IntegrationTest.SEED_MATCH + "\",\"status\":\"HELD\",\"seatIndexes\":[7,8]}");

        assertThat(next(received, "7")).isEqualTo("{\"seats\":{\"HELD\":[7,8]}}");
        assertThat(next(received, "{}")).as("heartbeat").isEqualTo("{\"seats\":{}}");
        socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(5, TimeUnit.SECONDS);
    }

    @Test
    void unknownOrMalformedMatchIsRefused() {
        assertRefused(UUID.randomUUID().toString(), 404);
        assertRefused("nope", 400);
    }

    private void assertRefused(String matchId, int status) {
        assertThatThrownBy(() -> connect(matchId, new LinkedBlockingQueue<>()))
                .hasCauseInstanceOf(WebSocketHandshakeException.class)
                .satisfies(e -> assertThat(((WebSocketHandshakeException) e.getCause()).getResponse().statusCode()).isEqualTo(status));
    }

    private WebSocket connect(String matchId, BlockingQueue<String> received) throws Exception {
        return HttpClient.newHttpClient().newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/api/v1/matches/" + matchId + "/seat-updates"), new WebSocket.Listener() {
                    @Override
                    public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                        received.add(data.toString());
                        ws.request(1);
                        return null;
                    }
                }).get(10, TimeUnit.SECONDS);
    }

    private static String next(BlockingQueue<String> received, String containing) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);   // in all, or heartbeats would keep it waiting forever
        String m;
        while ((m = received.poll(end - System.nanoTime(), TimeUnit.NANOSECONDS)) != null) if (m.contains(containing)) return m;
        throw new AssertionError("No message containing " + containing);
    }
}
