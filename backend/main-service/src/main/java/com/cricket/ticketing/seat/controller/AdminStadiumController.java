package com.cricket.ticketing.seat.controller;

import com.cricket.ticketing.seat.dto.AdminStadiumResponse;
import com.cricket.ticketing.seat.dto.CreateStadiumRequest;
import com.cricket.ticketing.seat.dto.LayoutImportRequest;
import com.cricket.ticketing.seat.dto.StadiumResponse;
import com.cricket.ticketing.seat.service.LayoutService;
import com.cricket.ticketing.seat.service.StadiumService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.List;
import java.util.UUID;

/** Needs role ADMIN (SecurityConfig). */
@RestController
@RequestMapping("/api/v1/admin/stadiums")
public class AdminStadiumController {

    private final StadiumService stadiumService;
    private final LayoutService layoutService;

    public AdminStadiumController(StadiumService stadiumService, LayoutService layoutService) {
        this.stadiumService = stadiumService;
        this.layoutService = layoutService;
    }

    @GetMapping
    public List<AdminStadiumResponse> list() {
        return stadiumService.list();
    }

    /** 201 + Location header pointing at the new resource (REST convention for creation). */
    @PostMapping
    public ResponseEntity<StadiumResponse> create(@Valid @RequestBody CreateStadiumRequest req) {
        StadiumResponse created = stadiumService.create(req);
        var location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/v1/stadiums/{id}/layout").buildAndExpand(created.id()).toUri();
        return ResponseEntity.created(location).body(created);
    }

    @PutMapping("/{stadiumId}")
    public StadiumResponse update(@PathVariable UUID stadiumId, @Valid @RequestBody CreateStadiumRequest req) {
        return stadiumService.update(stadiumId, req);
    }

    @DeleteMapping("/{stadiumId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID stadiumId) {
        stadiumService.delete(stadiumId);
    }

    /** PUT: replaces the whole layout (idempotent: sending it twice gives the same result). */
    @PutMapping("/{stadiumId}/layout")
    public StadiumResponse importLayout(@PathVariable UUID stadiumId, @Valid @RequestBody LayoutImportRequest req) {
        return layoutService.importLayout(stadiumId, req);
    }
}
