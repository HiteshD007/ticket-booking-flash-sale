package com.cricket.ticketing.seat.service.hold;

import com.cricket.ticketing.common.exception.ApiException;
import com.cricket.ticketing.common.resilience.RedisCircuitOpenException;
import com.cricket.ticketing.seat.repository.MatchSeatRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class RedisHoldStrategyTest {

    static final UUID MATCH = UUID.randomUUID(), BOOKING = UUID.randomUUID();
    static final List<Integer> SEATS = List.of(1, 2);

    RedisSeatHolds holds = mock(RedisSeatHolds.class);
    MatchSeatRepository matchSeats = mock(MatchSeatRepository.class);

    @BeforeEach
    void beginTx() { TransactionSynchronizationManager.initSynchronization(); }

    @AfterEach
    void endTx() { TransactionSynchronizationManager.clearSynchronization(); }

    /** D-022. The timed-out script may still have run, so the rollback must release even though the call "failed". */
    @Test
    void redisFailureIs503AndStillCompensates() {
        when(holds.tryHold(any(), any(), any(), any())).thenThrow(new QueryTimeoutException("timeout"));

        assertThatThrownBy(() -> new RedisHoldStrategy(holds, matchSeats).hold(MATCH, SEATS, BOOKING, Instant.now()))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("HOLDS_UNAVAILABLE");

        finish(TransactionSynchronization.STATUS_ROLLED_BACK);
        verify(holds).undoHold(MATCH, SEATS, BOOKING);
    }

    @Test
    void aHoldThatWasNeverSentNeedsNoCompensation() {
        when(holds.tryHold(any(), any(), any(), any())).thenThrow(new RedisCircuitOpenException());

        assertThatThrownBy(() -> new RedisHoldStrategy(holds, matchSeats).hold(MATCH, SEATS, BOOKING, Instant.now()))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("HOLDS_UNAVAILABLE");

        finish(TransactionSynchronization.STATUS_ROLLED_BACK);
        verify(holds, never()).undoHold(any(), any(), any());
    }

    /** The booking may have committed, so its hold must stay (the TTL cleans up otherwise). */
    @Test
    void unknownCommitOutcomeKeepsTheHold() {
        when(holds.tryHold(any(), any(), any(), any())).thenReturn(true);
        when(matchSeats.countAvailable(MATCH, SEATS)).thenReturn(2L);
        new RedisHoldStrategy(holds, matchSeats).hold(MATCH, SEATS, BOOKING, Instant.now());

        finish(TransactionSynchronization.STATUS_UNKNOWN);
        verify(holds, never()).undoHold(any(), any(), any());
    }

    private static void finish(int status) {
        TransactionSynchronizationManager.getSynchronizations().forEach(s -> s.afterCompletion(status));
    }
}
