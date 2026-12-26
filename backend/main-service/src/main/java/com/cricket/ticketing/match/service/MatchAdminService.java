package com.cricket.ticketing.match.service;

import com.cricket.ticketing.common.exception.BusinessRuleException;
import com.cricket.ticketing.common.exception.ConflictException;
import com.cricket.ticketing.match.config.MatchCacheConfig;
import com.cricket.ticketing.match.dto.*;
import com.cricket.ticketing.match.entity.MatchEntity;
import com.cricket.ticketing.match.entity.RefundPolicyTierEntity;
import com.cricket.ticketing.match.entity.SaleEntity;
import com.cricket.ticketing.match.repository.MatchRepository;
import com.cricket.ticketing.match.repository.RefundPolicyTierRepository;
import com.cricket.ticketing.match.repository.SaleRepository;
import com.cricket.ticketing.seat.dto.StadiumResponse;
import com.cricket.ticketing.seat.service.BlockPriceService;
import com.cricket.ticketing.seat.service.SeatInventoryService;
import com.cricket.ticketing.seat.service.StadiumService;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Admin writes for matches (A2–A4). Each public method is one transaction. */
@Service
public class MatchAdminService {

    private final MatchRepository matches;
    private final SaleRepository sales;
    private final RefundPolicyTierRepository refundTiers;
    private final MatchService matchService;
    private final StadiumService stadiumService;
    private final SeatInventoryService seatInventory;
    private final BlockPriceService blockPriceService;
    private final Clock clock;

    public MatchAdminService(MatchRepository matches, SaleRepository sales, RefundPolicyTierRepository refundTiers,
                             MatchService matchService, StadiumService stadiumService,
                             SeatInventoryService seatInventory, BlockPriceService blockPriceService, Clock clock) {
        this.matches = matches;
        this.sales = sales;
        this.refundTiers = refundTiers;
        this.matchService = matchService;
        this.stadiumService = stadiumService;
        this.seatInventory = seatInventory;
        this.blockPriceService = blockPriceService;
        this.clock = clock;
    }

    /**
     * Creates the match and one match_seats row per active seat, in the same transaction:
     * a match without inventory can never exist. Creating it also freezes the stadium's layout (D-008).
     */
    @Transactional
    public MatchDetailResponse create(CreateMatchRequest req) {
        StadiumResponse stadium = stadiumService.get(req.stadiumId());   // 404 if unknown
        if (stadium.totalCapacity() == 0) {
            throw new BusinessRuleException("STADIUM_HAS_NO_LAYOUT", "Import the stadium's layout before creating a match");
        }
        if (req.homeTeam().trim().equalsIgnoreCase(req.awayTeam().trim())) {
            throw new BusinessRuleException("SAME_TEAMS", "Home and away teams must differ");
        }
        MatchEntity match = matches.save(new MatchEntity(req.stadiumId(), req.homeTeam().trim(), req.awayTeam().trim(), req.startsAt()));
        seatInventory.createForMatch(match.getId(), req.stadiumId());
        return matchService.detail(match.getId());
    }

    @Transactional
    @CacheEvict(cacheNames = MatchCacheConfig.PRICES, key = "#matchId")   // runs after the commit (CacheConfig)
    public MatchPricesResponse setBlockPrices(UUID matchId, BlockPricesRequest req) {
        MatchEntity match = matchService.getMatch(matchId);
        Map<UUID, BigDecimal> prices = new LinkedHashMap<>();
        for (var item : req.prices()) {
            if (prices.put(item.blockId(), item.price()) != null) {
                throw new BusinessRuleException("DUPLICATE_BLOCK", "Block listed twice: " + item.blockId());
            }
        }
        blockPriceService.setPrices(matchId, match.getStadiumId(), prices);
        return matchService.currentPrices(matchId);
    }

    /**
     * Dynamic sale (D-020): window from endsAt or durationMinutes; coverage ALL / BLOCKS / SEATS.
     * Sales may overlap in time (best discount wins per seat), so there's no overlap check any more.
     */
    @Transactional
    @CacheEvict(cacheNames = MatchCacheConfig.PRICES, key = "#matchId")   // runs after the commit (CacheConfig)
    public SaleResponse createSale(UUID matchId, CreateSaleRequest req) {
        MatchEntity match = requireScheduled(matchId);

        if ((req.endsAt() == null) == (req.durationMinutes() == null)) {
            throw new BusinessRuleException("INVALID_SALE_WINDOW", "Give exactly one of endsAt or durationMinutes");
        }
        Instant endsAt = req.endsAt() != null ? req.endsAt() : req.startsAt().plus(Duration.ofMinutes(req.durationMinutes()));
        if (!endsAt.isAfter(req.startsAt())) {
            throw new BusinessRuleException("INVALID_SALE_WINDOW", "endsAt must be after startsAt");
        }
        if (endsAt.isAfter(match.getStartsAt())) {
            throw new BusinessRuleException("SALE_AFTER_MATCH_START", "A sale must end before the match starts");
        }

        SaleEntity.Scope scope = req.scope() != null ? req.scope() : SaleEntity.Scope.ALL;
        Set<UUID> blockIds = req.blockIds() != null ? new HashSet<>(req.blockIds()) : Set.of();
        Set<Integer> seatIndexes = req.seatIndexes() != null ? new HashSet<>(req.seatIndexes()) : Set.of();
        validateCoverage(match, scope, blockIds, seatIndexes);

        SaleEntity sale = sales.save(new SaleEntity(match, req.name(), req.startsAt(), endsAt, req.discountPercent(),
                scope, blockIds, seatIndexes));
        return SaleResponse.from(sale, clock.instant());
    }

    private void validateCoverage(MatchEntity match, SaleEntity.Scope scope, Set<UUID> blockIds, Set<Integer> seatIndexes) {
        switch (scope) {
            case ALL -> {
                if (!blockIds.isEmpty() || !seatIndexes.isEmpty()) {
                    throw new BusinessRuleException("INVALID_SALE_SCOPE", "An ALL sale takes no blockIds or seatIndexes");
                }
            }
            case BLOCKS -> {
                if (blockIds.isEmpty() || !seatIndexes.isEmpty()) {
                    throw new BusinessRuleException("INVALID_SALE_SCOPE", "A BLOCKS sale needs blockIds (and no seatIndexes)");
                }
                if (!stadiumService.blockIds(match.getStadiumId()).containsAll(blockIds)) {
                    throw new BusinessRuleException("BLOCK_NOT_IN_STADIUM", "Some blocks aren't in this match's stadium");
                }
            }
            case SEATS -> {
                if (seatIndexes.isEmpty() || !blockIds.isEmpty()) {
                    throw new BusinessRuleException("INVALID_SALE_SCOPE", "A SEATS sale needs seatIndexes (and no blockIds)");
                }
                int seatCount = stadiumService.seatCount(match.getStadiumId());
                if (seatIndexes.stream().anyMatch(i -> i >= seatCount)) {
                    throw new BusinessRuleException("UNKNOWN_SEAT", "Seat indexes must be below " + seatCount);
                }
            }
        }
    }

    /**
     * Replaces the policy. Rules: hours unique; a 0-hour tier (so every cancellation time matches one);
     * cancelling earlier never refunds less than cancelling later.
     */
    @Transactional
    public List<RefundTier> setRefundPolicy(UUID matchId, RefundPolicyRequest req) {
        MatchEntity match = requireScheduled(matchId);
        List<RefundTier> tiers = new ArrayList<>(req.tiers());
        tiers.sort(Comparator.comparingInt(RefundTier::minHoursBeforeStart).reversed());

        Set<Integer> hours = new HashSet<>();
        for (int i = 0; i < tiers.size(); i++) {
            RefundTier t = tiers.get(i);
            if (!hours.add(t.minHoursBeforeStart())) {
                throw new BusinessRuleException("DUPLICATE_TIER", "Two tiers for " + t.minHoursBeforeStart() + " hours");
            }
            if (i > 0 && t.refundPercent() > tiers.get(i - 1).refundPercent()) {
                throw new BusinessRuleException("TIERS_NOT_DESCENDING",
                        "Cancelling later can't refund more than cancelling earlier");
            }
        }
        if (!hours.contains(0)) {
            throw new BusinessRuleException("MISSING_ZERO_TIER", "Add a tier with minHoursBeforeStart = 0");
        }

        refundTiers.deleteByMatchId(matchId);   // bulk delete runs now, so the inserts below don't hit the unique key
        refundTiers.saveAll(tiers.stream()
                .map(t -> new RefundPolicyTierEntity(match, t.minHoursBeforeStart(), t.refundPercent()))
                .toList());
        return tiers;
    }

    private MatchEntity requireScheduled(UUID matchId) {
        MatchEntity match = matchService.getMatch(matchId);
        if (match.getStatus() != MatchEntity.Status.SCHEDULED) {
            throw new ConflictException("MATCH_NOT_SCHEDULED", "Match " + matchId + " is " + match.getStatus());
        }
        return match;
    }
}
