package com.cricket.ticketing.seat.repository;

import com.cricket.ticketing.seat.entity.BlockEntity;
import com.cricket.ticketing.seat.entity.SeatEntity;

import java.util.UUID;

/**
 * One flat row per seat, with its block and stand, read in a single query for the layout endpoint.
 * A projection (not entities): no persistence context, dirty checking or proxies for 100K seats.
 */
public record SeatLayoutRow(
        UUID standId, String standName, String gateNumber,
        UUID blockId, String blockCode, BlockEntity.Tier tier, boolean covered,
        String rowLabel, int seatNumber, int seatIndex, SeatEntity.SeatType seatType, boolean active) {
}
