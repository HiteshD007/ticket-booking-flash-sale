package com.cricket.ticketing.match.dto;

import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;

/** No stadiumId: the seats and prices belong to the stadium, so another stadium means another match. */
public record UpdateMatchRequest(
        @NotBlank @Size(max = 100) String homeTeam,
        @NotBlank @Size(max = 100) String awayTeam,
        @NotNull @Future Instant startsAt) {
}
