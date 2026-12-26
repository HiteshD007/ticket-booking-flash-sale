package com.cricket.ticketing.seat.service;

import com.cricket.ticketing.seat.entity.MatchSeatEntity.Status;
import com.cricket.ticketing.seat.repository.SeatStatusRow;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.cricket.ticketing.seat.service.SeatStatusCodec.*;
import static org.assertj.core.api.Assertions.assertThat;

class SeatStatusCodecTest {

    @Test
    void packsFourSeatsPerByteInSeatIndexOrder() {
        byte[] buf = encode(6, List.of(
                new SeatStatusRow(0, Status.AVAILABLE),
                new SeatStatusRow(1, Status.BOOKED),
                new SeatStatusRow(2, Status.AVAILABLE),
                new SeatStatusRow(3, Status.BLOCKED),
                new SeatStatusRow(4, Status.BOOKED)));
        // seat 5 has no row (inactive)

        assertThat(buf).hasSize(2);   // ceil(6 / 4)
        assertThat(get(buf, 0)).isEqualTo(AVAILABLE);
        assertThat(get(buf, 1)).isEqualTo(BOOKED);
        assertThat(get(buf, 2)).isEqualTo(AVAILABLE);
        assertThat(get(buf, 3)).isEqualTo(BLOCKED);
        assertThat(get(buf, 4)).isEqualTo(BOOKED);
        // byte 0 = seats 3,2,1,0 from the high bits down: 11 00 10 00
        assertThat(buf[0]).isEqualTo((byte) 0b11_00_10_00);
    }

    @Test
    void seatWithoutRowIsBlockedNeverAvailable() {
        byte[] buf = encode(3, List.of(new SeatStatusRow(0, Status.AVAILABLE)));
        assertThat(get(buf, 1)).isEqualTo(BLOCKED);
        assertThat(get(buf, 2)).isEqualTo(BLOCKED);
    }

    @Test
    void emptyStadiumGivesEmptyPayload() {
        assertThat(encode(0, List.of())).isEmpty();
    }
}
