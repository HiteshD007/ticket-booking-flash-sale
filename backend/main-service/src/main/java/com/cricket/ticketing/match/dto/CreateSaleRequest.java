package com.cricket.ticketing.match.dto;

import com.cricket.ticketing.match.entity.SaleEntity;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Window: give endsAt OR durationMinutes (exactly one). Coverage (D-020):
 *   ALL    → blockIds and seatIndexes empty
 *   BLOCKS → blockIds (blocks of the match's stadium)
 *   SEATS  → seatIndexes (seat_index values of the stadium)
 */
public record CreateSaleRequest(
        @NotBlank @Size(max = 100) String name,
        @NotNull Instant startsAt,
        Instant endsAt,
        @Positive @Max(60 * 24 * 30) Integer durationMinutes,
        @Min(0) @Max(100) int discountPercent,
        SaleEntity.Scope scope,                                   // null → ALL
        @Size(max = 1000) List<@NotNull UUID> blockIds,
        @Size(max = 10_000) List<@NotNull @Min(0) Integer> seatIndexes) {
}
