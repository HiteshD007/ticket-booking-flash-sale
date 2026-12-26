package com.cricket.ticketing.match.dto;

import com.cricket.ticketing.seat.entity.BlockEntity;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Per block: basePrice, and blockFinalPrice = best discount among open ALL/BLOCKS sales covering it.
 * Seat-level (SEATS) sales are listed in activeSales; the client applies them per seat (best discount
 * wins, D-020). Checkout always re-prices on the server, so the client's math is only for display.
 */
public record MatchPricesResponse(UUID matchId, List<SaleResponse> activeSales, List<BlockPrice> blocks) {

    public record BlockPrice(UUID blockId, String blockCode, String standName, BlockEntity.Tier tier,
                             BigDecimal basePrice, int blockDiscountPercent, BigDecimal blockFinalPrice) { }
}
