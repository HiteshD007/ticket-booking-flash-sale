package com.cricket.ticketing.booking.service;

import com.cricket.ticketing.IntegrationTest;
import com.cricket.ticketing.TestData;
import com.cricket.ticketing.booking.dto.CreateBookingRequest;
import com.cricket.ticketing.booking.entity.BookingEntity.Status;
import com.cricket.ticketing.common.exception.ApiException;
import com.cricket.ticketing.common.lock.RedisLock;
import com.cricket.ticketing.seat.dto.SeatBlockRequest;
import com.cricket.ticketing.seat.service.SeatInventoryService;
import com.cricket.ticketing.seat.service.SeatStatusCache;
import com.cricket.ticketing.seat.service.SeatStatusCodec;
import com.cricket.ticketing.seat.service.hold.RedisSeatHolds;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Phase 4 with real commits: after-commit and after-rollback callbacks never run inside a test transaction. */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class RedisHoldTest extends IntegrationTest {

    static final UUID MATCH = UUID.fromString(SEED_MATCH);
    static final UUID USER = UUID.fromString("00000000-0000-0000-0000-00000000c002");
    static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-00000000c004");

    @Autowired BookingService bookingService;
    @Autowired BookingWriter writer;
    @Autowired RedisSeatHolds holds;
    @Autowired SeatInventoryService inventory;
    @Autowired SeatStatusCache statusCache;
    @Autowired RedisLock lock;
    @Autowired JdbcTemplate jdbc;
    @Autowired MeterRegistry meters;

    @AfterEach
    void cleanUp() {
        TestData.resetBookings(jdbc, redis);
        jdbc.update("UPDATE match_seats SET status = 'AVAILABLE' WHERE status = 'BLOCKED'");
    }

    @Test
    void holdLivesOnlyInRedisWithATtl() {
        UUID id = book(USER, 200, 201);

        assertThat(redis.opsForValue().get(key(200))).isEqualTo(id.toString());
        assertThat(redis.getExpire(key(200))).isBetween(590L, 600L);
        assertThat(holds.liveHolds(MATCH)).containsExactlyInAnyOrder(200, 201);
        assertThat(pgStatus(200)).isEqualTo("AVAILABLE");
    }

    @Test
    void rolledBackCheckoutReleasesItsRedisHolds() {
        // Seat 211 is BOOKED in Postgres with no Redis hold: the script holds both seats, then the Postgres check fails.
        writer.confirm(book(OTHER, 211));

        assertThatThrownBy(() -> book(USER, 210, 211)).isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("SEATS_UNAVAILABLE");

        assertThat(holds.liveHolds(MATCH)).isEmpty();
        assertThat(redis.hasKey(key(210))).isFalse();
        assertThat(book(OTHER, 210)).isNotNull();   // free again straight away
    }

    @Test
    void confirmBooksInPostgresThenDropsTheHold() {
        UUID id = book(USER, 220, 221);
        assertThat(writer.confirm(id)).isEqualTo(Status.CONFIRMED);

        assertThat(pgStatus(220)).isEqualTo("BOOKED");
        assertThat(holds.liveHolds(MATCH)).isEmpty();
    }

    /** D-006: Redis loses its data, two people hold the same seat, only the first to confirm gets it. */
    @Test
    void lostHoldNeverDoubleBooksAndPartialConfirmIsUndone() {
        UUID first = book(USER, 230, 231);
        redis.delete(List.of(key(230), key(231), "holds:{" + MATCH + "}"));
        UUID second = book(OTHER, 231);

        assertThat(writer.confirm(second)).isEqualTo(Status.CONFIRMED);
        assertThat(writer.confirm(first)).isEqualTo(Status.FAILED);

        assertThat(jdbc.queryForObject("SELECT booking_id FROM match_seats ms JOIN seats s ON s.id = ms.seat_id "
                + "WHERE ms.match_id = ? AND s.seat_index = 231", UUID.class, MATCH)).isEqualTo(second);
        assertThat(pgStatus(230)).as("the seat the first booking did get is given back").isEqualTo("AVAILABLE");
    }

    @Test
    void releaseNeverDropsSomeoneElsesHold() {
        UUID mine = UUID.randomUUID(), theirs = UUID.randomUUID();
        Instant expiry = Instant.now().plusSeconds(60);
        assertThat(holds.tryHold(MATCH, List.of(240), theirs, expiry)).isTrue();

        assertThat(holds.release(MATCH, List.of(240, 241), mine)).containsExactly(241);
        assertThat(holds.liveHolds(MATCH)).containsExactly(240);
        assertThat(holds.release(MATCH, List.of(240), theirs)).containsExactly(240);
    }

    @Test
    void holdExpiresByItself() {
        assertThat(holds.tryHold(MATCH, List.of(245), UUID.randomUUID(), Instant.now().plusMillis(300))).isTrue();
        assertThat(holds.tryHold(MATCH, List.of(244, 245), UUID.randomUUID(), Instant.now().plusSeconds(60))).isFalse();
        await("the hold to expire", () -> holds.liveHolds(MATCH).isEmpty());
        await("the key to expire", () -> holds.tryHold(MATCH, List.of(244, 245), UUID.randomUUID(), Instant.now().plusSeconds(60)));
    }

    /** The message goes through Redis and back; without it, the cached snapshot would say AVAILABLE for a full second. */
    @Test
    void pubSubPatchesTheCachedSnapshot() {
        byte[] before = statusCache.get(MATCH);
        long loadedAt = System.nanoTime();
        assertThat(SeatStatusCodec.get(before, 250)).isEqualTo(SeatStatusCodec.AVAILABLE);

        UUID id = book(USER, 250);
        await("HELD", () -> SeatStatusCodec.get(statusCache.get(MATCH), 250) == SeatStatusCodec.HELD);
        assertThat(Duration.ofNanos(System.nanoTime() - loadedAt)).as("came from the message, not a reload").isLessThan(Duration.ofSeconds(1));
        assertThat(SeatStatusCodec.get(before, 250)).as("arrays already handed out never change").isEqualTo(SeatStatusCodec.AVAILABLE);

        writer.confirm(id);
        await("BOOKED", () -> SeatStatusCodec.get(statusCache.get(MATCH), 250) == SeatStatusCodec.BOOKED);
    }

    @Test
    void adminCannotBlockASeatInSomeonesCheckout() {
        book(USER, 260);
        var res = inventory.changeBlocked(MATCH, new SeatBlockRequest(List.of(260, 261), SeatBlockRequest.Action.BLOCK));
        assertThat(res.updated()).isEqualTo(1);
        assertThat(pgStatus(260)).isEqualTo("AVAILABLE");
        assertThat(pgStatus(261)).isEqualTo("BLOCKED");
    }

    @Test
    void sweeperReleasesRedisHoldsOfExpiredBookings() {
        UUID id = book(USER, 270);
        jdbc.update("UPDATE bookings SET expires_at = now() - interval '1 second' WHERE id = ?", id);
        assertThat(writer.expireBatch()).isEqualTo(1);
        assertThat(holds.liveHolds(MATCH)).isEmpty();
    }

    @Test
    void confirmedSeatsCountOnTheLeaderboard() {
        assertThat(mvc.get().uri("/api/v1/matches/top")).hasStatusOk().bodyJson().extractingPath("$.length()").isEqualTo(0);
        UUID id = book(USER, 280, 281);
        writer.confirm(id);
        writer.confirm(id);   // duplicate webhook: must not count twice

        assertThat(mvc.get().uri("/api/v1/matches/top")).hasStatusOk().bodyJson()
                .hasPathSatisfying("$[0].match.id", v -> v.assertThat().isEqualTo(SEED_MATCH))
                .hasPathSatisfying("$[0].seatsSold", v -> v.assertThat().isEqualTo(2));
    }

    @Test
    void checkoutsAndSalesAreCounted() {
        double created = count("booking.checkouts", "result", "CREATED"), taken = count("booking.checkouts", "result", "SEATS_UNAVAILABLE");
        double sold = count("booking.seats.sold");
        UUID id = book(USER, 290, 291);
        assertThatThrownBy(() -> book(OTHER, 291)).isInstanceOf(ApiException.class);
        writer.confirm(id);
        writer.confirm(id);   // must not count twice

        assertThat(count("booking.checkouts", "result", "CREATED") - created).isEqualTo(1);
        assertThat(count("booking.checkouts", "result", "SEATS_UNAVAILABLE") - taken).isEqualTo(1);
        assertThat(count("booking.seats.sold") - sold).isEqualTo(2);
    }

    private double count(String name, String... tags) { return meters.counter(name, tags).count(); }

    @Test
    void lockHasOneOwnerAndOnlyTheOwnerCanRelease() {
        var first = lock.tryLock("t", Duration.ofSeconds(30)).orElseThrow();
        assertThat(lock.tryLock("t", Duration.ofSeconds(30))).isEmpty();

        redis.delete("lock:t");   // as if the TTL ran out
        var second = lock.tryLock("t", Duration.ofSeconds(30)).orElseThrow();
        assertThat(first.release()).as("a late release must not remove the new owner's lock").isFalse();
        assertThat(lock.tryLock("t", Duration.ofSeconds(30))).isEmpty();
        assertThat(second.release()).isTrue();
    }

    private UUID book(UUID user, Integer... seats) {
        return bookingService.create(user, new CreateBookingRequest(MATCH, List.copyOf(Set.of(seats))), UUID.randomUUID().toString())
                .booking().id();
    }

    private String pgStatus(int seatIndex) {
        return jdbc.queryForObject("SELECT ms.status FROM match_seats ms JOIN seats s ON s.id = ms.seat_id "
                + "WHERE ms.match_id = ? AND s.seat_index = ?", String.class, MATCH, seatIndex);
    }

    private static String key(int seatIndex) { return "hold:{" + SEED_MATCH + "}:" + seatIndex; }

    private static void await(String what, BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) throw new AssertionError("Timed out waiting for " + what);
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
