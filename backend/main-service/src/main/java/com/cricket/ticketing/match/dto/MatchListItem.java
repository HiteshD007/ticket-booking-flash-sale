package com.cricket.ticketing.match.dto;

import com.cricket.ticketing.match.entity.MatchEntity;
import com.cricket.ticketing.match.entity.SaleEntity;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One match in the list (F2): teams, venue, date, sale status.
 * openDiscountPercent = best sale open now, 0 if none ("up to": it may cover only some seats).
 * nextSaleStartsAt = the next sale that hasn't started, or null.
 */
public record MatchListItem(UUID id, String homeTeam, String awayTeam, Instant startsAt, MatchEntity.Status status,
                            UUID stadiumId, String stadiumName, int openDiscountPercent, Instant nextSaleStartsAt) {

    public static MatchListItem from(MatchEntity m, String stadiumName, List<SaleEntity> sales, Instant now) {
        return new MatchListItem(m.getId(), m.getHomeTeam(), m.getAwayTeam(), m.getStartsAt(), m.getStatus(),
                m.getStadiumId(), stadiumName,
                sales.stream().filter(s -> s.isOpenAt(now)).mapToInt(SaleEntity::getDiscountPercent).max().orElse(0),
                sales.stream().map(SaleEntity::getStartsAt).filter(now::isBefore).min(Instant::compareTo).orElse(null));
    }
}
