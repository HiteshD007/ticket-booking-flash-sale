package com.cricket.ticketing;

import com.cricket.ticketing.seat.service.SeatStatusCache;
import com.cricket.ticketing.waitingroom.service.WaitingRoomService;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;

/**
 * Base for every integration test. Same annotations everywhere → Spring caches ONE context, so all
 * test classes share one app and one set of containers.
 *
 * @Transactional: each test rolls back at the end, so tests can't leak data into each other.
 * Works with MockMvc because the request runs on the test's thread (unlike a real HTTP server).
 */
// Jobs off: tests trigger expiry and the outbox relay explicitly, so nothing changes data mid-test.
@SpringBootTest(properties = {"booking.expiry-job.enabled=false", "messaging.relay.enabled=false", "waiting-room.admission-job.enabled=false",
        "replica.enabled=false",   // one database; ReplicaTest runs a real pair
        "messaging.retry-delay=200ms", "messaging.max-attempts=3",
        "services.payment=http://localhost:1"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
public abstract class IntegrationTest {

    protected static final String SEED_STADIUM = "00000000-0000-0000-0000-00000000a001";
    protected static final String SEED_MATCH = "00000000-0000-0000-0000-00000000b001";

    @Autowired
    protected MockMvcTester mvc;

    @Autowired
    protected StringRedisTemplate redis;

    @Autowired
    private SeatStatusCache seatStatusCache;

    @Autowired
    private WaitingRoomService waitingRoomService;

    /** The rollback only covers Postgres: Redis and the in-memory cache need an explicit reset. */
    @BeforeEach
    void resetRedisAndCaches() {
        TestData.flush(redis);
        seatStatusCache.clear();
        waitingRoomService.clearCache();
    }
}
