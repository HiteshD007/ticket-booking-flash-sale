package com.cricket.ticketing.seat.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * One connected browser: a small outbox and its own virtual thread that writes to the socket.
 *
 * A socket write blocks when the browser reads too slowly. With one shared sender thread, one phone on a bad
 * network would delay everybody. Here only its own thread waits, and once its outbox is full it's disconnected;
 * the browser then reconnects and reloads. Virtual threads make one thread per connection affordable.
 */
final class SeatViewer {

    static final int OUTBOX_SIZE = 50;   // ~10 s of updates at one per 200 ms

    private static final Logger log = LoggerFactory.getLogger(SeatViewer.class);
    private static final TextMessage HEARTBEAT = new TextMessage("{\"seats\":{}}");

    private final WebSocketSession session;
    private final long heartbeatNanos;
    private final BlockingQueue<TextMessage> outbox = new ArrayBlockingQueue<>(OUTBOX_SIZE);
    private final Thread writer;
    private volatile long lastPong = System.nanoTime();
    private volatile CloseStatus closeStatus = CloseStatus.NORMAL;

    SeatViewer(WebSocketSession session, Duration heartbeat) {
        this.session = session;
        this.heartbeatNanos = heartbeat.toNanos();
        this.writer = Thread.ofVirtual().name("seat-viewer-" + session.getId()).unstarted(this::writeLoop);
    }

    void start() { writer.start(); }

    /** Never blocks the caller. */
    void send(TextMessage message) {
        if (!outbox.offer(message)) stop(CloseStatus.SESSION_NOT_RELIABLE.withReason("Reading too slowly"));
    }

    void onPong() { lastPong = System.nanoTime(); }

    void stop(CloseStatus status) {
        closeStatus = status;
        writer.interrupt();
    }

    private void writeLoop() {
        long nextBeat = System.nanoTime() + heartbeatNanos;
        try {
            while (session.isOpen()) {
                TextMessage message = outbox.poll(nextBeat - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (message != null) session.sendMessage(message);

                long now = System.nanoTime();
                if (now - nextBeat >= 0) {
                    // A phone that lost its network never says goodbye. No answer to two pings → gone.
                    if (now - lastPong > heartbeatNanos * 5 / 2) {
                        closeStatus = CloseStatus.SESSION_NOT_RELIABLE.withReason("No heartbeat");
                        break;
                    }
                    session.sendMessage(new PingMessage());   // lets us detect a dead browser
                    session.sendMessage(HEARTBEAT);           // lets the browser detect a dead connection (JS can't see pings)
                    nextBeat = now + heartbeatNanos;
                }
            }
        } catch (InterruptedException e) {
            // stop() was called
        } catch (IOException | IllegalStateException e) {
            log.debug("Seat viewer {} dropped: {}", session.getId(), e.toString());
        } finally {
            try {
                session.close(closeStatus);
            } catch (IOException | IllegalStateException e) {
                log.debug("Closing seat viewer {} failed: {}", session.getId(), e.toString());
            }
        }
    }
}
