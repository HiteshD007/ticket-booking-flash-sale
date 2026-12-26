package com.cricket.ticketing.waitingroom.service;

import com.cricket.ticketing.IntegrationTest;
import com.cricket.ticketing.TestData;
import com.cricket.ticketing.TestTokens;
import com.cricket.ticketing.waitingroom.dto.WaitingRoomPlace;
import com.cricket.ticketing.waitingroom.dto.WaitingRoomPlace.State;
import com.cricket.ticketing.waitingroom.dto.WaitingRoomRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** The admission job is off; the tests call admitAll() themselves. */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class WaitingRoomTest extends IntegrationTest {

    static final UUID MATCH = UUID.fromString(SEED_MATCH);

    @Autowired WaitingRoomService service;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM waiting_rooms");
        TestData.resetBookings(jdbc, redis);
    }

    @Test
    void withoutARoomNothingChanges() {
        assertThat(service.place(MATCH, UUID.randomUUID(), true).state()).isEqualTo(State.NO_ROOM);
        assertThat(book(UUID.randomUUID(), "k", 300)).hasStatus(HttpStatus.CREATED);
    }

    @Test
    void firstComeFirstServedOnceOpenAndNeverMoreThanTheCap() {
        open(Instant.now().minusSeconds(1), 2);
        List<UUID> users = join(5);
        assertThat(place(users.get(4)).ahead()).isEqualTo(4);

        service.admitAll();
        service.admitAll();   // full: lets nobody else in
        assertThat(states(users)).containsExactly(State.ADMITTED, State.ADMITTED, State.WAITING, State.WAITING, State.WAITING);
        assertThat(place(users.get(2)).ahead()).isZero();
    }

    @Test
    void joiningAgainKeepsThePlace() {
        open(Instant.now().minusSeconds(1), 1);
        List<UUID> users = join(3);
        WaitingRoomPlace again = service.place(MATCH, users.getFirst(), true);
        assertThat(again.ahead()).isZero();
        assertThat(again.waiting()).isEqualTo(3);
    }

    @Test
    void earlyArrivalsGetARandomOrderAndAreAheadOfLaterOnes() {
        open(Instant.now().plusSeconds(3600), 100);
        List<UUID> early = join(50);
        assertThat(place(early.getFirst()).ahead()).as("not told before it opens").isNull();
        service.admitAll();
        assertThat(states(early)).as("nobody gets in before it opens").containsOnly(State.WAITING);

        open(Instant.now().minusSeconds(1), 1);
        UUID late = join(1).getFirst();
        List<Long> order = early.stream().map(u -> place(u).ahead()).toList();
        List<Long> sorted = new ArrayList<>(order);
        Collections.sort(sorted);
        assertThat(order).isNotEqualTo(sorted);   // chance of a false alarm: 1 in 50!
        assertThat(place(late).ahead()).isEqualTo(50);
    }

    @Test
    void manyInstancesAdmittingAtOnceStayWithinTheCap() {
        open(Instant.now().minusSeconds(1), 7);
        List<UUID> users = join(40);
        try (var pool = Executors.newFixedThreadPool(10)) {
            IntStream.range(0, 30).forEach(i -> pool.submit(() -> service.admitAll()));
        }
        assertThat(states(users)).filteredOn(s -> s == State.ADMITTED).hasSize(7);
    }

    @Test
    void someoneWhoLeavesIsReplacedAndMustJoinAgain() {
        open(Instant.now().minusSeconds(1), 1);
        List<UUID> users = join(2);
        service.admitAll();
        redis.opsForZSet().add("active:{" + MATCH + "}", users.get(0).toString(), Instant.now().minusSeconds(1).toEpochMilli());   // silent for 90 s
        service.admitAll();
        assertThat(states(users)).containsExactly(State.NOT_JOINED, State.ADMITTED);
        assertThat(book(users.get(0), "k", 301)).hasStatus(HttpStatus.CONFLICT);
    }

    @Test
    void stayingOnThePageDoesntExtendTheShoppingTime() {
        open(Instant.now().minusSeconds(1), 1);
        UUID user = join(1).getFirst();
        service.admitAll();
        long deadline = Instant.now().plusSeconds(5).toEpochMilli();
        redis.opsForZSet().add("deadline:{" + MATCH + "}", user.toString(), deadline);
        assertThat(place(user).shoppingUntil()).isEqualTo(Instant.ofEpochMilli(deadline));
        assertThat(redis.opsForZSet().score("active:{" + MATCH + "}", user.toString())).isEqualTo((double) deadline);
    }

    @Test
    void checkoutNeedsAPlaceAndGivesItBack() {
        open(Instant.now().minusSeconds(1), 1);
        UUID pushy = UUID.randomUUID();
        assertThat(book(pushy, "k", 302)).hasStatus(HttpStatus.CONFLICT).bodyJson().extractingPath("$.code").isEqualTo("NOT_ADMITTED");

        List<UUID> users = join(2);
        assertThat(book(users.get(0), "k", 302)).as("waiting isn't enough").hasStatus(HttpStatus.CONFLICT);
        service.admitAll();
        assertThat(book(users.get(0), "k", 302)).hasStatus(HttpStatus.CREATED);
        assertThat(book(users.get(0), "k", 302)).as("a repeat still gets its booking").hasStatusOk();
        assertThat(book(users.get(0), "k2", 303)).as("a new one needs a new place").hasStatus(HttpStatus.CONFLICT);

        service.admitAll();
        assertThat(place(users.get(1)).state()).isEqualTo(State.ADMITTED);
    }

    @Test
    void aFailedCheckoutKeepsThePlace() {
        UUID other = UUID.randomUUID();
        assertThat(book(other, "k", 304)).hasStatus(HttpStatus.CREATED);
        open(Instant.now().minusSeconds(1), 1);
        UUID user = join(1).getFirst();
        service.admitAll();
        assertThat(book(user, "a", 304)).hasStatus(HttpStatus.CONFLICT).bodyJson().extractingPath("$.code").isEqualTo("SEATS_UNAVAILABLE");
        assertThat(book(user, "b", 305)).hasStatus(HttpStatus.CREATED);
    }

    @Test
    void adminSwitchesItOnAndOff() {
        String uri = "/api/v1/admin/matches/" + MATCH + "/waiting-room";
        String body = "{\"opensAt\": \"2026-01-01T00:00:00Z\", \"maxActive\": 5}";
        assertThat(mvc.put().uri(uri).header("Authorization", TestTokens.user(UUID.randomUUID())).contentType(MediaType.APPLICATION_JSON).content(body))
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(mvc.put().uri(uri).header("Authorization", TestTokens.admin()).contentType(MediaType.APPLICATION_JSON).content(body)).hasStatusOk();
        assertThat(mvc.get().uri("/api/v1/matches/" + MATCH + "/waiting-room")).hasStatusOk().bodyJson().extractingPath("$.enabled").isEqualTo(true);
        assertThat(mvc.post().uri("/api/v1/waiting-rooms/" + MATCH + "/join")).hasStatus(HttpStatus.UNAUTHORIZED);

        assertThat(mvc.delete().uri(uri).header("Authorization", TestTokens.admin())).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(book(UUID.randomUUID(), "k", 306)).hasStatus(HttpStatus.CREATED);
    }

    private void open(Instant opensAt, int maxActive) { service.open(MATCH, new WaitingRoomRequest(opensAt, maxActive)); }

    private List<UUID> join(int n) {
        List<UUID> users = IntStream.range(0, n).mapToObj(i -> UUID.randomUUID()).toList();
        users.forEach(u -> service.place(MATCH, u, true));
        return users;
    }

    private WaitingRoomPlace place(UUID user) { return service.place(MATCH, user, false); }
    private List<State> states(List<UUID> users) { return users.stream().map(u -> place(u).state()).toList(); }

    private MvcTestResult book(UUID user, String key, int seat) {
        return mvc.post().uri("/api/v1/bookings").header("Authorization", TestTokens.user(user)).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content("{\"matchId\": \"" + MATCH + "\", \"seatIndexes\": [" + seat + "]}").exchange();
    }
}
