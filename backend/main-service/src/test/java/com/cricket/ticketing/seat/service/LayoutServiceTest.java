package com.cricket.ticketing.seat.service;

import com.cricket.ticketing.common.exception.ApiException;
import com.cricket.ticketing.seat.dto.LayoutImportRequest;
import com.cricket.ticketing.seat.dto.LayoutImportRequest.*;
import com.cricket.ticketing.seat.entity.BlockEntity.Tier;
import com.cricket.ticketing.seat.entity.SeatEntity.SeatType;
import com.cricket.ticketing.seat.entity.StadiumEntity;
import com.cricket.ticketing.seat.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class LayoutServiceTest {

    static final UUID STADIUM_ID = UUID.randomUUID();

    StadiumRepository stadiums = mock(StadiumRepository.class);
    StandRepository stands = mock(StandRepository.class);
    BlockRepository blocks = mock(BlockRepository.class);
    SeatRepository seats = mock(SeatRepository.class);
    MatchSeatRepository matchSeats = mock(MatchSeatRepository.class);
    LayoutService service = new LayoutService(stadiums, stands, blocks, seats, matchSeats);

    @BeforeEach
    void setUp() {
        when(stadiums.findById(STADIUM_ID)).thenReturn(Optional.of(new StadiumEntity("S", "India", null, 0)));
    }

    @Test
    void refusedOnceAMatchExists() {
        when(matchSeats.existsForStadium(STADIUM_ID)).thenReturn(true);
        assertCode(layout(row("A", 10, null)), "LAYOUT_IN_USE");
        verify(seats, never()).deleteByStadiumId(any());   // nothing touched
    }

    @Test
    void duplicateRowIsRejectedBeforeAnyDelete() {
        assertCode(layout(row("A", 10, null), row("A", 12, null)), "DUPLICATE_ROW");
        verify(seats, never()).deleteByStadiumId(any());
    }

    @Test
    void specialSeatMustExistInRow() {
        assertCode(layout(row("A", 10, List.of(new SpecialSeat(11, SeatType.WHEELCHAIR)))), "SPECIAL_SEAT_OUT_OF_RANGE");
    }

    private static RowInput row(String label, int count, List<SpecialSeat> special) {
        return new RowInput(label, count, special);
    }

    private static LayoutImportRequest layout(RowInput... rows) {
        return new LayoutImportRequest(List.of(new StandInput("North", "G1",
                List.of(new BlockInput("NA", Tier.LOWER, false, List.of(rows))))));
    }

    private void assertCode(LayoutImportRequest req, String code) {
        assertThatThrownBy(() -> service.importLayout(STADIUM_ID, req))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo(code);
    }
}
