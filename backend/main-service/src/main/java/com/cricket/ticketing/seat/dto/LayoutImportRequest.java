package com.cricket.ticketing.seat.dto;

import com.cricket.ticketing.seat.entity.BlockEntity;
import com.cricket.ticketing.seat.entity.SeatEntity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.util.List;

/**
 * Full layout, replacing any previous one. Seats are described per row as a count (1…seatCount),
 * not one object per seat: 100K seats would be a huge request.
 * seat_index is assigned from the order of this payload (stands → blocks → rows → seats).
 */
public record LayoutImportRequest(@NotEmpty @Valid List<StandInput> stands) {

    public record StandInput(
            @NotBlank @Size(max = 100) String name,
            @Size(max = 20) String gateNumber,
            @NotEmpty @Valid List<BlockInput> blocks) {
    }

    public record BlockInput(
            @NotBlank @Size(max = 20) String code,
            @NotNull BlockEntity.Tier tier,
            boolean covered,
            @NotEmpty @Valid List<RowInput> rows) {
    }

    public record RowInput(
            @NotBlank @Size(max = 10) String label,
            @Min(1) @Max(200) int seatCount,
            @Valid List<SpecialSeat> specialSeats) {   // optional: seats that aren't STANDARD
    }

    public record SpecialSeat(@Min(1) int number, @NotNull SeatEntity.SeatType type) {
    }
}
