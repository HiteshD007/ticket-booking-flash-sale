package com.cricket.ticketing.booking.controller;

import com.cricket.ticketing.booking.dto.SalesStatsResponse;
import com.cricket.ticketing.booking.service.SalesStatsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Needs role ADMIN (SecurityConfig). */
@RestController
@RequestMapping("/api/v1/admin/matches")
public class AdminStatsController {

    private final SalesStatsService stats;

    public AdminStatsController(SalesStatsService stats) {
        this.stats = stats;
    }

    /** A5: seats sold and revenue, in total and per block. May be a few seconds old. */
    @GetMapping("/{matchId}/stats")
    public SalesStatsResponse stats(@PathVariable UUID matchId) {
        return stats.forMatch(matchId);
    }
}
