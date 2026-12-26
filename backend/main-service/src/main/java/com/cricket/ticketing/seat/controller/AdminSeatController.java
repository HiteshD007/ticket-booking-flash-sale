package com.cricket.ticketing.seat.controller;

import com.cricket.ticketing.seat.dto.SeatBlockRequest;
import com.cricket.ticketing.seat.dto.SeatBlockResponse;
import com.cricket.ticketing.seat.service.SeatInventoryService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** NOTE (Phase 7): no auth yet (see AdminStadiumController). */
@RestController
@RequestMapping("/api/v1/admin/matches")
public class AdminSeatController {

    private final SeatInventoryService inventory;

    public AdminSeatController(SeatInventoryService inventory) {
        this.inventory = inventory;
    }

    /** PATCH: a partial change to the match's inventory (only the listed seats). */
    @PatchMapping("/{matchId}/seats")
    public SeatBlockResponse changeBlocked(@PathVariable UUID matchId, @Valid @RequestBody SeatBlockRequest req) {
        return inventory.changeBlocked(matchId, req);
    }
}
