package com.cricket.ticketing.seat.controller;

import com.cricket.ticketing.IntegrationTest;
import com.cricket.ticketing.seat.service.SeatStatusCodec;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;

class SeatControllerTest extends IntegrationTest {

    @Test
    void layoutGroupsSeatsByStandBlockRow() {
        assertThat(mvc.get().uri("/api/v1/stadiums/{id}/layout?v=1", SEED_STADIUM))
                .hasStatusOk()
                .bodyJson()
                .hasPathSatisfying("$.seatCount", v -> v.assertThat().isEqualTo(1920))
                .hasPathSatisfying("$.stands.length()", v -> v.assertThat().isEqualTo(4))
                .hasPathSatisfying("$.stands[0].blocks.length()", v -> v.assertThat().isEqualTo(3))
                .hasPathSatisfying("$.stands[0].blocks[0].rows.length()", v -> v.assertThat().isEqualTo(10))
                .hasPathSatisfying("$.stands[0].blocks[0].rows[0].seats[0].index", v -> v.assertThat().isEqualTo(0));
    }

    @Test
    void seatStatusIsTwoBitsPerSeat() throws Exception {
        var result = mvc.get().uri("/api/v1/matches/{id}/seat-status", SEED_MATCH).exchange();

        assertThat(result).hasStatusOk().hasContentType(MediaType.APPLICATION_OCTET_STREAM);
        byte[] body = result.getResponse().getContentAsByteArray();
        assertThat(body).hasSize(480);   // 1920 seats / 4 per byte
        for (int i = 0; i < 1920; i++) {
            assertThat(SeatStatusCodec.get(body, i)).as("seat %d", i).isEqualTo(SeatStatusCodec.AVAILABLE);
        }
    }

    @Test
    void seatStatusForUnknownMatchIs404() {
        assertThat(mvc.get().uri("/api/v1/matches/{id}/seat-status", "00000000-0000-0000-0000-000000000000"))
                .hasStatus(HttpStatus.NOT_FOUND);
    }
}
