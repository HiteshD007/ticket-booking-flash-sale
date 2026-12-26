package com.cricket.ticketing.seat.dto;

import com.cricket.ticketing.seat.entity.BlockEntity;

import java.math.BigDecimal;
import java.util.UUID;

/** Base price of one block for one match (D-013). Public view for the match module. */
public record BlockPriceView(UUID blockId, String blockCode, String standName, BlockEntity.Tier tier, BigDecimal price) {
}
