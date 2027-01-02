package com.cricket.ticketing.match.service;

import com.cricket.ticketing.common.tx.TxCallbacks;
import com.cricket.ticketing.match.dto.MatchSummary;
import com.cricket.ticketing.match.dto.TopMatchResponse;
import com.cricket.ticketing.match.entity.MatchEntity;
import com.cricket.ticketing.match.repository.MatchRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * All-time top-selling matches: a ZSET matchId → seats sold, kept sorted by Redis on every ZINCRBY.
 * Why not GROUP BY + ORDER BY in Postgres: that re-counts every sold seat on each read.
 * Display only: an increment lost in a crash makes a count slightly low; Postgres has the real numbers.
 */
@Service
public class TopMatchesService {

    static final String KEY = "leaderboard:seats-sold";

    private static final Logger log = LoggerFactory.getLogger(TopMatchesService.class);

    private final StringRedisTemplate redis;
    private final MatchRepository matches;

    public TopMatchesService(StringRedisTemplate redis, MatchRepository matches) {
        this.redis = redis;
        this.matches = matches;
    }

    /** Call inside the confirming transaction; counts only once it has committed. NOTE: cancellation (F11) must subtract. */
    public void recordSold(UUID matchId, int seats) {
        TxCallbacks.afterCommit("Updating the top-matches leaderboard",
                () -> redis.opsForZSet().incrementScore(KEY, matchId.toString(), seats));
    }

    /** Cancelled or deleted. */
    public void remove(UUID matchId) {
        TxCallbacks.afterCommit("Removing a match from the leaderboard", () -> redis.opsForZSet().remove(KEY, matchId.toString()));
    }

    public List<TopMatchResponse> top(int limit) {
        Set<TypedTuple<String>> ranked;
        try {
            ranked = redis.opsForZSet().reverseRangeWithScores(KEY, 0, limit - 1);   // highest first
        } catch (DataAccessException e) {
            log.warn("Leaderboard unavailable: {}", e.toString());
            return List.of();   // a missing widget, not a broken page (D-014)
        }
        if (ranked == null || ranked.isEmpty()) return List.of();

        Map<UUID, MatchEntity> byId = matches.findAllById(ranked.stream().map(t -> UUID.fromString(t.getValue())).toList())
                .stream().collect(Collectors.toMap(MatchEntity::getId, Function.identity()));
        return ranked.stream()
                .filter(t -> {   // a payment that lands during a cancellation can bring it back for a moment
                    MatchEntity m = byId.get(UUID.fromString(t.getValue()));
                    return m != null && m.getStatus() != MatchEntity.Status.CANCELLED;
                })
                .map(t -> new TopMatchResponse(MatchSummary.from(byId.get(UUID.fromString(t.getValue()))), t.getScore().longValue()))
                .toList();
    }
}
