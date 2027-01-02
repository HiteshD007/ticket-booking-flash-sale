package com.cricket.ticketing.waitingroom.controller;

import com.cricket.ticketing.common.security.CurrentUserId;
import com.cricket.ticketing.waitingroom.dto.AdminWaitingRoomResponse;
import com.cricket.ticketing.waitingroom.dto.WaitingRoomInfo;
import com.cricket.ticketing.waitingroom.dto.WaitingRoomPlace;
import com.cricket.ticketing.waitingroom.dto.WaitingRoomRequest;
import com.cricket.ticketing.waitingroom.service.WaitingRoomService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
class WaitingRoomController {

    private final WaitingRoomService service;

    WaitingRoomController(WaitingRoomService service) {
        this.service = service;
    }

    /** Does this match have one? Public and cached by the CDN: every visitor of the match page asks. */
    @GetMapping("/matches/{matchId}/waiting-room")
    ResponseEntity<WaitingRoomInfo> info(@PathVariable UUID matchId) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofSeconds(2)).cachePublic()).body(service.info(matchId));
    }

    /** Safe to repeat: the first place counts. Outside /matches, which the CDN may cache; this answer is personal. */
    @PostMapping("/waiting-rooms/{matchId}/join")
    WaitingRoomPlace join(@CurrentUserId UUID userId, @PathVariable UUID matchId) {
        return service.place(matchId, userId, true);
    }

    @GetMapping("/waiting-rooms/{matchId}")
    WaitingRoomPlace place(@CurrentUserId UUID userId, @PathVariable UUID matchId) {
        return service.place(matchId, userId, false);
    }

    @GetMapping("/admin/matches/{matchId}/waiting-room")
    AdminWaitingRoomResponse settings(@PathVariable UUID matchId) {
        return service.settings(matchId);
    }

    @PutMapping("/admin/matches/{matchId}/waiting-room")
    WaitingRoomInfo open(@PathVariable UUID matchId, @Valid @RequestBody WaitingRoomRequest req) {
        return service.open(matchId, req);
    }

    /** Everyone may shop again at once. */
    @DeleteMapping("/admin/matches/{matchId}/waiting-room")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable UUID matchId) {
        service.remove(matchId);
    }
}
