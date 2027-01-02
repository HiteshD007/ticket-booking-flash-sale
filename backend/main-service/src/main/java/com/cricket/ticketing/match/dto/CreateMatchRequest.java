package com.cricket.ticketing.match.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** prices: optional, but then for every block. Saved together with the match, so it never shows up unbookable. */
public record CreateMatchRequest(
        @NotNull UUID stadiumId,
        @NotBlank @Size(max = 100) String homeTeam,
        @NotBlank @Size(max = 100) String awayTeam,
        @NotNull @Future Instant startsAt,
        @Size(max = 1000) @Valid List<BlockPricesRequest.@NotNull Item> prices) {

    public CreateMatchRequest(UUID stadiumId, String homeTeam, String awayTeam, Instant startsAt) {
        this(stadiumId, homeTeam, awayTeam, startsAt, null);
    }
}
