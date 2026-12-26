package com.cricket.ticketing.match.dto;

import com.cricket.ticketing.match.entity.MatchEntity;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** stadium.layoutVersion lets the client build the cacheable layout URL: /stadiums/{id}/layout?v={layoutVersion}. */
public record MatchDetailResponse(UUID id, String homeTeam, String awayTeam, Instant startsAt, MatchEntity.Status status,
                                  Stadium stadium, List<SaleResponse> sales, List<RefundTier> refundPolicy) {

    public record Stadium(UUID id, String name, int layoutVersion, int totalCapacity) { }
}
