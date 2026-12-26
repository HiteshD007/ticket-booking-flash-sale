package com.cricket.ticketing.match.service;

import com.cricket.ticketing.common.exception.BusinessRuleException;
import com.cricket.ticketing.match.entity.SaleEntity;
import com.cricket.ticketing.match.repository.SaleRepository;
import com.cricket.ticketing.seat.dto.BlockPriceView;
import com.cricket.ticketing.seat.service.BlockPriceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The one place that decides what a seat costs right now (D-013 + D-020):
 *   base = block price for the match; discount = best among open sales covering the seat; final = PriceCalculator.
 * Used by the prices endpoint (display) and by checkout (the price actually charged and snapshotted).
 */
@Service
@Transactional(readOnly = true)
public class SalePricingService {

    public record SeatRef(int seatIndex, UUID blockId) { }

    private final SaleRepository sales;
    private final BlockPriceService blockPrices;
    private final Clock clock;

    public SalePricingService(SaleRepository sales, BlockPriceService blockPrices, Clock clock) {
        this.sales = sales;
        this.blockPrices = blockPrices;
        this.clock = clock;
    }

    /** seatIndex → final price. 422 PRICE_NOT_SET if a seat's block has no price for this match. */
    public Map<Integer, BigDecimal> priceSeats(UUID matchId, Collection<SeatRef> seats) {
        List<SaleEntity> open = openSales(matchId, clock.instant());
        Map<UUID, BigDecimal> base = blockPrices.getPrices(matchId).stream()
                .collect(Collectors.toMap(BlockPriceView::blockId, BlockPriceView::price));

        Map<Integer, BigDecimal> result = new LinkedHashMap<>();
        for (SeatRef seat : seats) {
            BigDecimal price = base.get(seat.blockId());
            if (price == null) {
                throw new BusinessRuleException("PRICE_NOT_SET", "Seat " + seat.seatIndex() + " has no price yet");
            }
            result.put(seat.seatIndex(), PriceCalculator.finalPrice(price, bestDiscount(open, seat)));
        }
        return result;
    }

    public List<SaleEntity> openSales(UUID matchId, Instant now) {
        return sales.findByMatch_IdOrderByStartsAt(matchId).stream().filter(s -> s.isOpenAt(now)).toList();
    }

    /** D-020: overlapping sales are allowed; the customer gets the highest discount that covers the seat. */
    static int bestDiscount(List<SaleEntity> openSales, SeatRef seat) {
        return openSales.stream()
                .filter(s -> s.covers(seat.blockId(), seat.seatIndex()))
                .mapToInt(SaleEntity::getDiscountPercent)
                .max().orElse(0);
    }

    static int bestBlockDiscount(List<SaleEntity> openSales, UUID blockId) {
        return openSales.stream()
                .filter(s -> s.coversWholeBlock(blockId))
                .mapToInt(SaleEntity::getDiscountPercent)
                .max().orElse(0);
    }
}
