package com.cricket.ticketing.common.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;

/**
 * Between "please stop" and closing the port: keep answering for a few seconds, but tell the API gateway to close each
 * connection it uses. Otherwise a checkout could be sent on a kept connection in the very moment we close it, and
 * nobody would know whether it was done. New connections are refused afterwards, and those the gateway may safely repeat.
 */
@Component
class DrainBeforeShutdown extends OncePerRequestFilter implements SmartLifecycle {

    private final Duration drain;
    private volatile boolean running, draining;

    DrainBeforeShutdown(@Value("${shutdown.drain}") Duration drain) {
        this.drain = drain;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        if (draining) response.setHeader("Connection", "close");
        chain.doFilter(request, response);
    }

    @Override public void start() { running = true; }
    @Override public boolean isRunning() { return running; }

    /** The highest phase stops first, before the web server. */
    @Override public int getPhase() { return Integer.MAX_VALUE; }

    @Override
    public void stop() {
        draining = true;
        try {
            Thread.sleep(drain);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        running = false;
    }
}
