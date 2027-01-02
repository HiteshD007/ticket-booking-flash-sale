package com.cricket.ticketing.match.service;

import com.cricket.ticketing.common.exception.BusinessRuleException;
import com.cricket.ticketing.common.exception.ConflictException;
import com.cricket.ticketing.common.exception.NotFoundException;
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

/** Admin writes for matches (A2–A4, D-067 to D-069). Each public method is one transaction. */
@Service
public class MatchAdminService {

    /** Two matches in one stadium start at least this far apart (D-069). */
    static final Duration STADIUM_GAP = Duration.ofHours(4);

    private final MatchRepository matches;
    private final SaleRepository sales;
    private final RefundPolicyTierRepository refundTiers;
    private final MatchService matchService;
    private final StadiumService stadiumService;
    private final SeatInventoryService seatInventory;
    private final BlockPriceService blockPriceService;
    private final MatchBookings bookings;
    private final TopMatchesService topMatches;
    private final Clock clock;

    public MatchAdminService(MatchRepository matches, SaleRepository sales, RefundPolicyTierRepository refundTiers,
                             MatchService matchService, StadiumService stadiumService,
                             SeatInventoryService seatInventory, BlockPriceService blockPriceService,
                             MatchBookings bookings, TopMatchesService topMatches, Clock clock) {
        this.matches = matches;
        this.sales = sales;
        this.refundTiers = refundTiers;
        this.matchService = matchService;
        this.stadiumService = stadiumService;
        this.seatInventory = seatInventory;
        this.blockPriceService = blockPriceService;
        this.bookings = bookings;
        this.topMatches = topMatches;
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
        requireDifferentTeams(req.homeTeam(), req.awayTeam());
        requireStadiumFree(req.stadiumId(), req.startsAt(), null);
        MatchEntity match = matches.save(new MatchEntity(req.stadiumId(), req.homeTeam().trim(), req.awayTeam().trim(), req.startsAt()));
        seatInventory.createForMatch(match.getId(), req.stadiumId());
        if (req.prices() != null) {
            Map<UUID, BigDecimal> prices = byBlock(req.prices());
            if (!prices.keySet().containsAll(stadiumService.blockIds(req.stadiumId()))) {
                throw new BusinessRuleException("PRICES_INCOMPLETE", "Give a price for every block, or none");
            }
            blockPriceService.setPrices(match.getId(), req.stadiumId(), prices);
        }
        return matchService.detail(match.getId());
    }

    @Transactional(readOnly = true)
    public AdminMatchResponse get(UUID matchId) {
        MatchDetailResponse match = matchService.detail(matchId);
        boolean open = match.status() == MatchEntity.Status.SCHEDULED && clock.instant().isBefore(match.startsAt());
        return new AdminMatchResponse(match, matchService.currentPrices(matchId), open && !bookings.hasLive(matchId), !bookings.hasAny(matchId));
    }

    /** Only while nobody has a live booking: they bought this match at this time. */
    @Transactional
    public MatchDetailResponse update(UUID matchId, UpdateMatchRequest req) {
        MatchEntity match = lockNotStarted(matchId);
        if (bookings.hasLive(matchId)) {
            throw new ConflictException("MATCH_HAS_BOOKINGS", "People have booked this match. Its teams and time can't change; cancel it instead");
        }
        requireDifferentTeams(req.homeTeam(), req.awayTeam());
        if (sales.existsByMatch_IdAndEndsAtAfter(matchId, req.startsAt())) {
            throw new BusinessRuleException("SALE_AFTER_MATCH_START", "A sale would end after the new start. Change or delete the sale first");
        }
        requireStadiumFree(match.getStadiumId(), req.startsAt(), matchId);
        match.update(req.homeTeam().trim(), req.awayTeam().trim(), req.startsAt());
        matches.flush();
        return matchService.detail(matchId);
    }

    /** Only if it was never booked: bookings and payments need their match (D-068). */
    @Transactional
    @CacheEvict(cacheNames = MatchCacheConfig.PRICES, key = "#matchId")
    public void delete(UUID matchId) {
        lock(matchId);
        if (bookings.hasAny(matchId)) {
            throw new ConflictException("MATCH_HAS_BOOKINGS", "This match has bookings. Cancel it instead");
        }
        matches.deleteInBulk(matchId);   // seats, prices, sales, … go with it (ON DELETE CASCADE)
        topMatches.remove(matchId);
    }

    /**
     * Stops all sales at once. The bookings are ended and refunded in the background (BookingWriter.cancelBatch),
     * because there can be thousands (D-067). Repeating it changes nothing.
     */
    @Transactional
    public MatchDetailResponse cancel(UUID matchId) {
        lock(matchId);
        if (matchService.getMatch(matchId).getStatus() != MatchEntity.Status.CANCELLED) {
            lockNotStarted(matchId).cancel();
            matches.flush();
            topMatches.remove(matchId);
        }
        return matchService.detail(matchId);
    }

    @Transactional
    @CacheEvict(cacheNames = MatchCacheConfig.PRICES, key = "#matchId")   // runs after the commit (CacheConfig)
    public MatchPricesResponse setBlockPrices(UUID matchId, BlockPricesRequest req) {
        MatchEntity match = matchService.getMatch(matchId);
        blockPriceService.setPrices(matchId, match.getStadiumId(), byBlock(req.prices()));
        return matchService.currentPrices(matchId);
    }

    private static Map<UUID, BigDecimal> byBlock(List<BlockPricesRequest.Item> items) {
        Map<UUID, BigDecimal> prices = new LinkedHashMap<>();
        for (var item : items) {
            if (prices.put(item.blockId(), item.price()) != null) {
                throw new BusinessRuleException("DUPLICATE_BLOCK", "Block listed twice: " + item.blockId());
            }
        }
        return prices;
    }

    /**
     * Dynamic sale (D-020): window from endsAt or durationMinutes; coverage ALL / BLOCKS / SEATS.
     * Sales may overlap in time (best discount wins per seat), so there's no overlap check any more.
     */
    @Transactional
    @CacheEvict(cacheNames = MatchCacheConfig.PRICES, key = "#matchId")   // runs after the commit (CacheConfig)
    public SaleResponse createSale(UUID matchId, CreateSaleRequest req) {
        MatchEntity match = requireScheduled(matchId);
        SaleEntity sale = sales.save(applied(match, null, req));
        return SaleResponse.from(sale, clock.instant());
    }

    /** Also while it runs. Existing bookings keep their price. */
    @Transactional
    @CacheEvict(cacheNames = MatchCacheConfig.PRICES, key = "#matchId")
    public SaleResponse updateSale(UUID matchId, UUID saleId, CreateSaleRequest req) {
        MatchEntity match = requireScheduled(matchId);
        return SaleResponse.from(applied(match, getSale(matchId, saleId), req), clock.instant());
    }

    /** An open sale ends with this. */
    @Transactional
    @CacheEvict(cacheNames = MatchCacheConfig.PRICES, key = "#matchId")
    public void deleteSale(UUID matchId, UUID saleId) {
        sales.delete(getSale(matchId, saleId));
        sales.flush();
    }

    private SaleEntity getSale(UUID matchId, UUID saleId) {
        return sales.findByIdAndMatch_Id(saleId, matchId).orElseThrow(() -> NotFoundException.of("Sale", saleId));
    }

    /** Checks the request, then changes `existing`, or makes a new sale if that's null. */
    private SaleEntity applied(MatchEntity match, SaleEntity existing, CreateSaleRequest req) {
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

        if (existing == null) {
            return new SaleEntity(match, req.name(), req.startsAt(), endsAt, req.discountPercent(), scope, blockIds, seatIndexes);
        }
        existing.update(req.name(), req.startsAt(), endsAt, req.discountPercent(), scope, blockIds, seatIndexes);
        return existing;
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

    private static void requireDifferentTeams(String home, String away) {
        if (home.trim().equalsIgnoreCase(away.trim())) {
            throw new BusinessRuleException("SAME_TEAMS", "Home and away teams must differ");
        }
    }

    /** Other stadiums may have a match at the same time. The lock makes check and save one step. */
    private void requireStadiumFree(UUID stadiumId, Instant startsAt, UUID except) {
        stadiumService.lock(stadiumId);
        if (matches.existsBetween(stadiumId, startsAt.minus(STADIUM_GAP), startsAt.plus(STADIUM_GAP), except)) {
            throw new ConflictException("STADIUM_BUSY", "This stadium has another match within " + STADIUM_GAP.toHours() + " hours of that time");
        }
    }

    private void lock(UUID matchId) {
        matches.lock(matchId).orElseThrow(() -> NotFoundException.of("Match", matchId));
    }

    private MatchEntity lockNotStarted(UUID matchId) {
        lock(matchId);
        MatchEntity match = requireScheduled(matchId);
        if (!clock.instant().isBefore(match.getStartsAt())) {
            throw new ConflictException("MATCH_STARTED", "This match has already started");
        }
        return match;
    }

    private MatchEntity requireScheduled(UUID matchId) {
        MatchEntity match = matchService.getMatch(matchId);
        if (match.getStatus() != MatchEntity.Status.SCHEDULED) {
            throw new ConflictException("MATCH_NOT_SCHEDULED", "Match " + matchId + " is " + match.getStatus());
        }
        return match;
    }
}
