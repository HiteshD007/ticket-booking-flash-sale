package com.cricket.ticketing.seat.controller;

import com.cricket.ticketing.common.exception.NotFoundException;
import com.cricket.ticketing.seat.service.SeatStatusCache;
import com.cricket.ticketing.seat.service.SeatUpdateBroadcaster;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PongMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriTemplate;

import java.util.Map;
import java.util.UUID;

/**
 * GET /api/v1/matches/{matchId}/seat-updates, upgraded to a WebSocket. Server → browser only; anything the
 * browser sends is ignored. Plain WebSocket, no STOMP (D-026): the URL already says which match.
 */
@Component
public class SeatUpdatesSocket extends TextWebSocketHandler implements HandshakeInterceptor {

    static final String PATH = "/api/v1/matches/*/seat-updates";
    private static final UriTemplate TEMPLATE = new UriTemplate("/api/v1/matches/{matchId}/seat-updates");
    private static final String MATCH_ID = "matchId";

    private final SeatUpdateBroadcaster broadcaster;
    private final SeatStatusCache seatStatus;

    public SeatUpdatesSocket(SeatUpdateBroadcaster broadcaster, SeatStatusCache seatStatus) {
        this.broadcaster = broadcaster;
        this.seatStatus = seatStatus;
    }

    /** Refuse bad ids while it's still plain HTTP, so the client gets a 400 or 404. */
    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                   Map<String, Object> attributes) {
        try {
            UUID matchId = UUID.fromString(TEMPLATE.match(request.getURI().getPath()).get(MATCH_ID));
            seatStatus.get(matchId);   // throws if there's no such match; cached, so a rush of connections costs one load
            attributes.put(MATCH_ID, matchId);
            return true;
        } catch (IllegalArgumentException e) {
            response.setStatusCode(HttpStatus.BAD_REQUEST);
        } catch (NotFoundException e) {
            response.setStatusCode(HttpStatus.NOT_FOUND);
        }
        return false;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler, Exception e) { }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) { broadcaster.join(matchId(session), session); }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) { broadcaster.leave(matchId(session), session); }

    @Override
    protected void handlePongMessage(WebSocketSession session, PongMessage message) { broadcaster.pong(matchId(session), session); }

    private static UUID matchId(WebSocketSession session) { return (UUID) session.getAttributes().get(MATCH_ID); }
}
