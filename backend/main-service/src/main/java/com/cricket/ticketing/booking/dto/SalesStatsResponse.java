package com.cricket.ticketing.booking.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** A5. `sold` and `revenue` count confirmed bookings only, at the price that was paid. */
public record SalesStatsResponse(UUID matchId, long seats, long sold, long blocked, BigDecimal revenue, List<Block> blocks) {

    public record Block(String standName, String blockCode, long seats, long sold, long blocked, BigDecimal revenue) { }
}
