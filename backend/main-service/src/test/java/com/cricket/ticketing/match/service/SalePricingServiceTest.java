package com.cricket.ticketing.match.service;

import com.cricket.ticketing.match.entity.MatchEntity;
import com.cricket.ticketing.match.entity.SaleEntity;
import com.cricket.ticketing.match.entity.SaleEntity.Scope;
import com.cricket.ticketing.match.service.SalePricingService.SeatRef;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** D-020: overlapping sales, best discount per seat. */
class SalePricingServiceTest {

    static final Instant T = Instant.parse("2027-01-01T00:00:00Z");
    static final UUID BLOCK_A = UUID.randomUUID();
    static final UUID BLOCK_B = UUID.randomUUID();
    final MatchEntity match = new MatchEntity(UUID.randomUUID(), "X", "Y", T.plusSeconds(86_400));

    SaleEntity sale(int discount, Scope scope, Set<UUID> blocks, Set<Integer> seats) {
        return new SaleEntity(match, "s", T, T.plusSeconds(3600), discount, scope, blocks, seats);
    }

    @Test
    void bestDiscountAmongCoveringSalesWins() {
        var open = List.of(
                sale(10, Scope.ALL, Set.of(), Set.of()),
                sale(30, Scope.BLOCKS, Set.of(BLOCK_A), Set.of()),
                sale(50, Scope.SEATS, Set.of(), Set.of(7)));

        assertThat(SalePricingService.bestDiscount(open, new SeatRef(1, BLOCK_A))).isEqualTo(30);   // ALL + BLOCKS
        assertThat(SalePricingService.bestDiscount(open, new SeatRef(1, BLOCK_B))).isEqualTo(10);   // ALL only
        assertThat(SalePricingService.bestDiscount(open, new SeatRef(7, BLOCK_B))).isEqualTo(50);   // ALL + SEATS
    }

    @Test
    void noCoveringSaleMeansNoDiscount() {
        var open = List.of(sale(30, Scope.BLOCKS, Set.of(BLOCK_A), Set.of()));
        assertThat(SalePricingService.bestDiscount(open, new SeatRef(1, BLOCK_B))).isZero();
    }

    @Test
    void blockDisplayPriceIgnoresSeatLevelSales() {
        var open = List.of(sale(10, Scope.ALL, Set.of(), Set.of()), sale(90, Scope.SEATS, Set.of(), Set.of(1)));
        assertThat(SalePricingService.bestBlockDiscount(open, BLOCK_A)).isEqualTo(10);
    }
}
