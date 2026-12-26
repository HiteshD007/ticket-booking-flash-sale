package com.cricket.ticketing.common.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.web.server.context.WebServerGracefulShutdownLifecycle;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class DrainBeforeShutdownTest {

    final DrainBeforeShutdown drain = new DrainBeforeShutdown(Duration.ofMillis(300));

    @Test
    void whileDrainingRequestsAreAnsweredButConnectionsClosed() throws Exception {
        drain.start();
        assertThat(connectionHeader()).isNull();

        Thread stopping = Thread.ofVirtual().start(drain::stop);
        Thread.sleep(100);
        assertThat(stopping.isAlive()).as("still draining").isTrue();
        assertThat(connectionHeader()).isEqualTo("close");
        stopping.join();
        assertThat(drain.isRunning()).isFalse();
    }

    /** Spring stops the highest phase first. */
    @Test
    void drainsBeforeTheWebServerStops() {
        assertThat(drain.getPhase()).isGreaterThan(new WebServerGracefulShutdownLifecycle(null).getPhase());
    }

    private String connectionHeader() throws Exception {
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        drain.doFilter(new MockHttpServletRequest(), response, chain);
        assertThat(chain.getRequest()).as("answered").isNotNull();
        return response.getHeader("Connection");
    }
}
