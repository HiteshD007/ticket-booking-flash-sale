package com.cricket.ticketing.booking.service;

import com.cricket.ticketing.IntegrationTest;
import com.cricket.ticketing.TestData;
import com.cricket.ticketing.booking.dto.CreateBookingRequest;
import com.cricket.ticketing.common.exception.ApiException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 3's core demo: many users hit the same seats at the same moment.
 * No test transaction: every checkout commits (or rolls back) for real, in parallel, like production.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ConcurrencyTest extends IntegrationTest {

    static final UUID MATCH = UUID.fromString(SEED_MATCH);
    static final int USERS = 60;
    static final List<UUID> userIds = new ArrayList<>();

    @Autowired BookingService bookingService;
    @Autowired JdbcTemplate jdbc;

    @BeforeAll
    static void users() {
        for (int i = 0; i < USERS; i++) {
            userIds.add(UUID.randomUUID());
        }
    }

    @AfterEach
    void reset() {
        TestData.resetBookings(jdbc, redis);
    }

    @AfterAll
    static void cleanUp(@Autowired JdbcTemplate jdbc, @Autowired StringRedisTemplate redis) {
        TestData.resetBookings(jdbc, redis);
    }

    /** 50 users, one seat, all at once. The naive version double-books; every real strategy has exactly one winner. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"naive", "conditional", "pessimistic", "optimistic", "redis"})
    void oneSeatManyBuyers(String strategy) throws Exception {
        Result r = run(strategy, 50, 50, i -> List.of(500));

        System.out.printf("%-12s winners=%d conflicts=%d errors=%d%n", strategy, r.success, r.conflict, r.errors);
        assertThat(r.errors).as("unexpected errors").isZero();
        if (strategy.equals("naive")) {
            assertThat(r.success).as("naive check-then-act lets several buyers 'win' the same seat").isGreaterThan(1);
        } else {
            assertThat(r.success).isEqualTo(1);
            assertThat(r.conflict).isEqualTo(49);
        }
    }

    /**
     * Rough comparison under contention: 60 users, 2 seats each, picked from 20 hot seats, 16 in parallel.
     * Not a real benchmark (one JVM, one laptop, Testcontainers): proper load tests are Phase 14.
     * The invariant is what matters: no seat is ever held by two bookings.
     */
    @Test
    void compareStrategiesUnderContention() throws Exception {
        System.out.println();
        System.out.println("strategy     ok  409  err   total ms   p95 ms");
        for (String strategy : List.of("conditional", "pessimistic", "optimistic", "redis")) {
            Random rnd = new Random(42);   // same workload for every strategy
            List<List<Integer>> picks = new ArrayList<>();
            for (int i = 0; i < USERS; i++) {
                int a = 600 + rnd.nextInt(20);
                int b = 600 + rnd.nextInt(20);
                picks.add(a == b ? List.of(a) : List.of(a, b));
            }
            Result r = run(strategy, USERS, 16, picks::get);
            System.out.printf("%-12s %3d  %3d  %3d   %8d   %6d%n", strategy, r.success, r.conflict, r.errors, r.totalMs, r.p95Ms);

            assertThat(r.errors).isZero();
            assertThat(r.success).isPositive().isLessThanOrEqualTo(20);
            assertThat(seatsHeldTwice()).as("no seat held by two bookings").isZero();
            TestData.resetBookings(jdbc, redis);
        }
    }

    record Result(int success, int conflict, int errors, long totalMs, long p95Ms) { }

    interface Seats { List<Integer> forUser(int i); }

    /** All tasks wait on one latch, then start together, to maximise overlap. */
    private Result run(String strategy, int requests, int threads, Seats seats) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger ok = new AtomicInteger(), conflict = new AtomicInteger(), errors = new AtomicInteger();
        List<Long> latencies = new CopyOnWriteArrayList<>();
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < requests; i++) {
            UUID user = userIds.get(i);
            List<Integer> mySeats = seats.forUser(i);
            futures.add(pool.submit(() -> {
                start.await();
                long t0 = System.nanoTime();
                try {
                    bookingService.create(user, new CreateBookingRequest(MATCH, mySeats), UUID.randomUUID().toString(), strategy);
                    ok.incrementAndGet();
                } catch (ApiException e) {
                    if (e.getStatus().value() == 409) conflict.incrementAndGet(); else errors.incrementAndGet();
                } catch (Exception e) {
                    errors.incrementAndGet();
                    e.printStackTrace();
                } finally {
                    latencies.add((System.nanoTime() - t0) / 1_000_000);
                }
                return null;
            }));
        }
        long t0 = System.nanoTime();
        start.countDown();
        for (Future<?> f : futures) f.get(60, TimeUnit.SECONDS);
        long totalMs = (System.nanoTime() - t0) / 1_000_000;
        pool.shutdown();

        List<Long> sorted = latencies.stream().sorted().toList();
        long p95 = sorted.get((int) Math.ceil(sorted.size() * 0.95) - 1);
        return new Result(ok.get(), conflict.get(), errors.get(), totalMs, p95);
    }

    /** Seats that appear in more than one live booking: must always be 0 (R3). */
    private int seatsHeldTwice() {
        Integer n = jdbc.queryForObject("""
                SELECT count(*) FROM (
                  SELECT bs.match_seat_id FROM booking_seats bs JOIN bookings b ON b.id = bs.booking_id
                  WHERE b.status IN ('PENDING_PAYMENT', 'CONFIRMED')
                  GROUP BY bs.match_seat_id HAVING count(*) > 1) d
                """, Integer.class);
        return n == null ? 0 : n;
    }
}
