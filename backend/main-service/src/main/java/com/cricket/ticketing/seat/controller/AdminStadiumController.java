package com.cricket.ticketing.seat.controller;

import com.cricket.ticketing.seat.dto.CreateStadiumRequest;
import com.cricket.ticketing.seat.dto.LayoutImportRequest;
import com.cricket.ticketing.seat.dto.StadiumResponse;
import com.cricket.ticketing.seat.service.LayoutService;
import com.cricket.ticketing.seat.service.StadiumService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.UUID;

/** NOTE (Phase 7): /admin/** has NO auth yet. The gateway's auth filter + role ADMIN protect it there. */
@RestController
@RequestMapping("/api/v1/admin/stadiums")
public class AdminStadiumController {

    private final StadiumService stadiumService;
    private final LayoutService layoutService;

    public AdminStadiumController(StadiumService stadiumService, LayoutService layoutService) {
        this.stadiumService = stadiumService;
        this.layoutService = layoutService;
    }

    /** 201 + Location header pointing at the new resource (REST convention for creation). */
    @PostMapping
    public ResponseEntity<StadiumResponse> create(@Valid @RequestBody CreateStadiumRequest req) {
        StadiumResponse created = stadiumService.create(req);
        var location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/v1/stadiums/{id}/layout").buildAndExpand(created.id()).toUri();
        return ResponseEntity.created(location).body(created);
    }

    /** PUT: replaces the whole layout (idempotent: sending it twice gives the same result). */
    @PutMapping("/{stadiumId}/layout")
    public StadiumResponse importLayout(@PathVariable UUID stadiumId, @Valid @RequestBody LayoutImportRequest req) {
        return layoutService.importLayout(stadiumId, req);
    }
}
