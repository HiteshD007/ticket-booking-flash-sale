package com.cricket.ticketing.seat.controller;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration(proxyBeanMethods = false)
@EnableWebSocket
class SeatUpdatesConfig implements WebSocketConfigurer {

    private final SeatUpdatesSocket socket;

    SeatUpdatesConfig(SeatUpdatesSocket socket) {
        this.socket = socket;
    }

    /**
     * Any origin may connect: the data is public and no user identity is involved. NOTE (Phase 7): a socket that
     * uses a login cookie must check the origin, because CORS doesn't protect WebSockets.
     */
    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(socket, SeatUpdatesSocket.PATH).addInterceptors(socket).setAllowedOriginPatterns("*");
    }
}
