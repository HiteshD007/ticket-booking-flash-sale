package com.cricket.ticketing.match.service;

import com.cricket.ticketing.common.exception.ApiException;
import com.cricket.ticketing.match.dto.CreateMatchRequest;
import com.cricket.ticketing.match.dto.CreateSaleRequest;
import com.cricket.ticketing.match.dto.RefundPolicyRequest;
import com.cricket.ticketing.match.dto.RefundTier;
import com.cricket.ticketing.match.entity.MatchEntity;
import com.cricket.ticketing.match.entity.SaleEntity;
import com.cricket.ticketing.match.repository.MatchRepository;
import com.cricket.ticketing.match.repository.RefundPolicyTierRepository;
import com.cricket.ticketing.match.repository.SaleRepository;
import com.cricket.ticketing.seat.dto.StadiumResponse;
import com.cricket.ticketing.seat.service.BlockPriceService;
import com.cricket.ticketing.seat.service.SeatInventoryService;
import com.cricket.ticketing.seat.service.StadiumService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Plain unit test: constructor injection means `new MatchAdminService(mocks…)` works with no Spring
 * context, so these run in milliseconds.
 */
class MatchAdminServiceTest {

    static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    static final UUID MATCH_ID = UUID.randomUUID();
    static final UUID STADIUM_ID = UUID.randomUUID();

    MatchRepository matches = mock(MatchRepository.class);
    SaleRepository sales = mock(SaleRepository.class);
    RefundPolicyTierRepository tiers = mock(RefundPolicyTierRepository.class);
    MatchService matchService = mock(MatchService.class);
    StadiumService stadiumService = mock(StadiumService.class);
    SeatInventoryService inventory = mock(SeatInventoryService.class);
    BlockPriceService prices = mock(BlockPriceService.class);
    MatchBookings bookings = mock(MatchBookings.class);
    MatchAdminService service;

    MatchEntity match = new MatchEntity(STADIUM_ID, "Mumbai", "Chennai", NOW.plusSeconds(30 * 86_400));

    @BeforeEach
    void setUp() {
        service = new MatchAdminService(matches, sales, tiers, matchService, stadiumService, inventory, prices, bookings, mock(TopMatchesService.class),
                Clock.fixed(NOW, ZoneOffset.UTC));
        when(matchService.getMatch(MATCH_ID)).thenReturn(match);
    }

    @Test
    void createRejectsStadiumWithoutLayout() {
        when(stadiumService.get(STADIUM_ID)).thenReturn(new StadiumResponse(STADIUM_ID, "S", "India", null, 0, 1));
        var req = new CreateMatchRequest(STADIUM_ID, "Mumbai", "Chennai", NOW.plusSeconds(86_400));

        assertCode(() -> service.create(req), "STADIUM_HAS_NO_LAYOUT");
        verify(inventory, never()).createForMatch(any(), any());
    }

    @Test
    void createRejectsSameTeams() {
        when(stadiumService.get(STADIUM_ID)).thenReturn(new StadiumResponse(STADIUM_ID, "S", "India", null, 100, 2));
        var req = new CreateMatchRequest(STADIUM_ID, "Mumbai", " mumbai ", NOW.plusSeconds(86_400));

        assertCode(() -> service.create(req), "SAME_TEAMS");
    }

    @Test
    void saleMustEndBeforeMatchStarts() {
        var req = sale(NOW, match.getStartsAt().plusSeconds(1), null, null, null, null);
        assertCode(() -> service.createSale(MATCH_ID, req), "SALE_AFTER_MATCH_START");
    }

    @Test
    void saleWindowMustBePositive() {
        var req = sale(NOW.plusSeconds(100), NOW, null, null, null, null);
        assertCode(() -> service.createSale(MATCH_ID, req), "INVALID_SALE_WINDOW");
    }

    @Test
    void saleNeedsExactlyOneOfEndsAtOrDuration() {
        assertCode(() -> service.createSale(MATCH_ID, sale(NOW, NOW.plusSeconds(60), 10, null, null, null)), "INVALID_SALE_WINDOW");
        assertCode(() -> service.createSale(MATCH_ID, sale(NOW, null, null, null, null, null)), "INVALID_SALE_WINDOW");
    }

    @Test
    void blocksSaleNeedsBlocksOfThisStadium() {
        assertCode(() -> service.createSale(MATCH_ID, sale(NOW, null, 60, SaleEntity.Scope.BLOCKS, List.of(), null)),
                "INVALID_SALE_SCOPE");
        when(stadiumService.blockIds(STADIUM_ID)).thenReturn(Set.of(UUID.randomUUID()));
        assertCode(() -> service.createSale(MATCH_ID, sale(NOW, null, 60, SaleEntity.Scope.BLOCKS, List.of(UUID.randomUUID()), null)),
                "BLOCK_NOT_IN_STADIUM");
    }

    @Test
    void seatsSaleIndexesMustExist() {
        when(stadiumService.seatCount(STADIUM_ID)).thenReturn(100);
        assertCode(() -> service.createSale(MATCH_ID, sale(NOW, null, 60, SaleEntity.Scope.SEATS, null, List.of(5, 100))),
                "UNKNOWN_SEAT");
    }

    private static CreateSaleRequest sale(Instant start, Instant end, Integer minutes, SaleEntity.Scope scope,
                                          List<UUID> blocks, List<Integer> seats) {
        return new CreateSaleRequest("S", start, end, minutes, 10, scope, blocks, seats);
    }

    @Test
    void refundPolicyNeedsZeroHourTier() {
        var req = new RefundPolicyRequest(List.of(new RefundTier(168, 90), new RefundTier(48, 50)));
        assertCode(() -> service.setRefundPolicy(MATCH_ID, req), "MISSING_ZERO_TIER");
    }

    @Test
    void refundPolicyRejectsDuplicateHours() {
        var req = new RefundPolicyRequest(List.of(new RefundTier(48, 50), new RefundTier(48, 40), new RefundTier(0, 0)));
        assertCode(() -> service.setRefundPolicy(MATCH_ID, req), "DUPLICATE_TIER");
    }

    @Test
    void refundPolicyRejectsLaterCancellationRefundingMore() {
        var req = new RefundPolicyRequest(List.of(new RefundTier(168, 50), new RefundTier(48, 90), new RefundTier(0, 0)));
        assertCode(() -> service.setRefundPolicy(MATCH_ID, req), "TIERS_NOT_DESCENDING");
    }

    @Test
    void cancelledMatchCantGetASale() {
        match.cancel();
        var req = sale(NOW, NOW.plusSeconds(3600), null, null, null, null);
        assertCode(() -> service.createSale(MATCH_ID, req), "MATCH_NOT_SCHEDULED");
    }

    private static void assertCode(Runnable call, String code) {
        assertThatThrownBy(call::run).isInstanceOf(ApiException.class).extracting("code").isEqualTo(code);
    }
}
