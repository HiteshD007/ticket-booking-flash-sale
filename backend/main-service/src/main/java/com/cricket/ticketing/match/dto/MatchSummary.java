package com.cricket.ticketing.match.dto;

import com.cricket.ticketing.match.entity.MatchEntity;

import java.time.Instant;
import java.util.UUID;

/** The basics of a match (e.g. on the leaderboard). Times are UTC (ISO-8601); the UI converts to local time. */
public record MatchSummary(
        UUID id,
        String homeTeam,
        String awayTeam,
        Instant startsAt,
        MatchEntity.Status status,
        UUID stadiumId
) {

    public static MatchSummary from(MatchEntity m) {
        return new MatchSummary(m.getId(), m.getHomeTeam(), m.getAwayTeam(), m.getStartsAt(), m.getStatus(), m.getStadiumId());
    }
}
