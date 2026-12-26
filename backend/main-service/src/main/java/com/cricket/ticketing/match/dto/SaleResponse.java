package com.cricket.ticketing.match.dto;

import com.cricket.ticketing.match.entity.SaleEntity;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** blockIds / seatIndexes are filled only for BLOCKS / SEATS scope; the client applies seat-level sales itself. */
public record SaleResponse(UUID id, String name, Instant startsAt, Instant endsAt, int discountPercent, boolean openNow,
                           SaleEntity.Scope scope, List<UUID> blockIds, List<Integer> seatIndexes) {

    public static SaleResponse from(SaleEntity s, Instant now) {
        return new SaleResponse(s.getId(), s.getName(), s.getStartsAt(), s.getEndsAt(), s.getDiscountPercent(),
                s.isOpenAt(now), s.getScope(),
                s.getBlockIds().stream().sorted().toList(),
                s.getSeatIndexes().stream().sorted().toList());
    }
}
