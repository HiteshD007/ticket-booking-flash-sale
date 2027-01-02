package com.cricket.ticketing.match.service;

import com.cricket.ticketing.common.api.PageResponse;
import com.cricket.ticketing.common.exception.ConflictException;
import com.cricket.ticketing.common.exception.NotFoundException;
import com.cricket.ticketing.common.replica.FromReplica;
import com.cricket.ticketing.match.config.MatchCacheConfig;
import com.cricket.ticketing.match.dto.*;
import com.cricket.ticketing.match.entity.MatchEntity;
import com.cricket.ticketing.match.entity.SaleEntity;
import com.cricket.ticketing.match.repository.MatchRepository;
import com.cricket.ticketing.match.repository.RefundPolicyTierRepository;
import com.cricket.ticketing.match.repository.SaleRepository;
import com.cricket.ticketing.seat.dto.StadiumResponse;
import com.cricket.ticketing.seat.service.BlockPriceService;
import com.cricket.ticketing.seat.service.StadiumService;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Public, read-only match queries. Cross-module calls go through the seat module's services
 * (StadiumService, BlockPriceService), never its repositories or entities (D-011): in Phase 7 these
 * calls become HTTP calls with the same shape.
 */
@Service
@Transactional(readOnly = true)   // class level: applies to every public method
public class MatchService {

    private final MatchRepository matches;
    private final SaleRepository sales;
    private final RefundPolicyTierRepository refundTiers;
    private final StadiumService stadiumService;
    private final BlockPriceService blockPriceService;
    private final SalePricingService pricing;
    private final Clock clock;

    public MatchService(MatchRepository matches, SaleRepository sales, RefundPolicyTierRepository refundTiers,
                        StadiumService stadiumService, BlockPriceService blockPriceService,
                        SalePricingService pricing, Clock clock) {
        this.matches = matches;
        this.sales = sales;
        this.refundTiers = refundTiers;
        this.stadiumService = stadiumService;
        this.blockPriceService = blockPriceService;
        this.pricing = pricing;
        this.clock = clock;
    }

    /** Upcoming scheduled matches, soonest first (F2). `from` defaults to now. */
    @FromReplica
    public PageResponse<MatchListItem> listUpcoming(Instant from, int page, int size) {
        Instant start = from != null ? from : clock.instant();
        var pageable = PageRequest.of(page, size, Sort.by("startsAt").ascending());
        return listItems(matches.findByStatusAndStartsAtGreaterThanEqual(MatchEntity.Status.SCHEDULED, start, pageable));
    }

    /** For the admin: cancelled ones too, and from the primary, so a change shows at once. */
    public PageResponse<MatchListItem> listForAdmin(boolean past, int page, int size) {
        Instant now = clock.instant();
        Sort byStart = Sort.by("startsAt");
        return listItems(past ? matches.findByStartsAtLessThan(now, PageRequest.of(page, size, byStart.descending()))
                : matches.findByStartsAtGreaterThanEqual(now, PageRequest.of(page, size, byStart.ascending())));
    }

    private PageResponse<MatchListItem> listItems(Page<MatchEntity> found) {
        Instant now = clock.instant();
        Map<UUID, String> stadiumNames = stadiumService.names(found.map(MatchEntity::getStadiumId).toSet());
        Map<UUID, List<SaleEntity>> salesByMatch = sales.findByMatch_IdInAndEndsAtAfter(found.map(MatchEntity::getId).toSet(), now)
                .stream().collect(Collectors.groupingBy(s -> s.getMatch().getId()));
        return PageResponse.from(found, m -> MatchListItem.from(m, stadiumNames.get(m.getStadiumId()),
                salesByMatch.getOrDefault(m.getId(), List.of()), now));
    }

    @FromReplica
    public MatchDetailResponse detail(UUID matchId) {
        MatchEntity m = getMatch(matchId);
        Instant now = clock.instant();
        StadiumResponse stadium = stadiumService.get(m.getStadiumId());
        List<SaleResponse> saleList = sales.findByMatch_IdOrderByStartsAt(matchId).stream()
                .map(s -> SaleResponse.from(s, now)).toList();
        List<RefundTier> policy = refundTiers.findByMatch_IdOrderByMinHoursBeforeStartDesc(matchId).stream()
                .map(t -> new RefundTier(t.getMinHoursBeforeStart(), t.getRefundPercent())).toList();
        return new MatchDetailResponse(m.getId(), m.getHomeTeam(), m.getAwayTeam(), m.getStartsAt(), m.getStatus(),
                new MatchDetailResponse.Stadium(stadium.id(), stadium.name(), stadium.layoutVersion(), stadium.totalCapacity()),
                saleList, policy);
    }

    /**
     * Base price per block + the best block-wide discount, and every open sale (incl. seat-level ones).
     * Cache-aside in Redis for 10 s, evicted by MatchAdminService. So a sale can show up to 10 s late (plus the
     * HTTP cache); checkout prices the seats itself and never reads this.
     */
    @Cacheable(cacheNames = MatchCacheConfig.PRICES, key = "#matchId")
    public MatchPricesResponse prices(UUID matchId) {
        return currentPrices(matchId);
    }

    /** Uncached. For admin writes, which must see their own uncommitted change and not cache it. */
    MatchPricesResponse currentPrices(UUID matchId) {
        getMatch(matchId);
        Instant now = clock.instant();
        List<SaleEntity> open = pricing.openSales(matchId, now);

        List<MatchPricesResponse.BlockPrice> blocks = blockPriceService.getPrices(matchId).stream()
                .map(p -> {
                    int discount = SalePricingService.bestBlockDiscount(open, p.blockId());
                    return new MatchPricesResponse.BlockPrice(p.blockId(), p.blockCode(), p.standName(), p.tier(),
                            p.price(), discount, PriceCalculator.finalPrice(p.price(), discount));
                })
                .toList();
        return new MatchPricesResponse(matchId, open.stream().map(s -> SaleResponse.from(s, now)).toList(), blocks);
    }

    /** D-021: bookable any time before kick-off while SCHEDULED; a sale only changes the price. */
    public BookableMatch requireBookable(UUID matchId) {
        MatchEntity m = getMatch(matchId);
        if (m.getStatus() != MatchEntity.Status.SCHEDULED || !clock.instant().isBefore(m.getStartsAt())) {
            throw new ConflictException("MATCH_NOT_BOOKABLE", "Match " + matchId + " is not open for booking");
        }
        return new BookableMatch(m.getId(), m.getStadiumId(), m.getStartsAt());
    }

    MatchEntity getMatch(UUID matchId) {
        return matches.findById(matchId).orElseThrow(() -> NotFoundException.of("Match", matchId));
    }
}
