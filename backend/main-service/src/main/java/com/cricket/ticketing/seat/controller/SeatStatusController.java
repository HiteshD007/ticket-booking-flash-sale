package com.cricket.ticketing.seat.controller;

import com.cricket.ticketing.seat.service.SeatStatusCache;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.UUID;

@RestController
public class SeatStatusController {

    private final SeatStatusCache seatStatus;

    public SeatStatusController(SeatStatusCache seatStatus) {
        this.seatStatus = seatStatus;
    }

    /**
     * Raw bytes, 2 bits per seat in seat_index order: 0 AVAILABLE · 1 HELD · 2 BOOKED · 3 BLOCKED.
     * Decode: (buf[i >> 2] >> ((i & 3) * 2)) & 0b11. Binary rather than JSON: ~25 KB for 100K seats (D-008).
     * max-age=1: a CDN in front answers most polls itself.
     */
    @GetMapping(value = "/api/v1/matches/{matchId}/seat-status", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ResponseEntity<byte[]> seatStatus(@PathVariable UUID matchId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofSeconds(1)).cachePublic())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(seatStatus.get(matchId));
    }
}
