package com.cricket.ticketing.match.controller;

import com.cricket.ticketing.common.api.PageResponse;
import com.cricket.ticketing.match.dto.MatchDetailResponse;
import com.cricket.ticketing.match.dto.MatchPricesResponse;
import com.cricket.ticketing.match.dto.MatchListItem;
import com.cricket.ticketing.match.dto.TopMatchResponse;
import com.cricket.ticketing.match.service.MatchService;
import com.cricket.ticketing.match.service.TopMatchesService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Public browse endpoints. Cache-Control lets browsers and the CDN absorb most of this traffic (D-008).
 * The times are how stale each page may be: checkout never trusts any of it and re-checks on the server.
 */
@RestController
@RequestMapping("/api/v1/matches")
public class MatchController {

    private static final Duration MATCH_INFO = Duration.ofSeconds(60);
    private static final Duration PRICES = Duration.ofSeconds(10);

    private final MatchService matchService;
    private final TopMatchesService topMatches;

    public MatchController(MatchService matchService, TopMatchesService topMatches) {
        this.matchService = matchService;
        this.topMatches = topMatches;
    }

    /** Constraints on plain params are checked by Spring's built-in method validation → 400 ProblemDetail. */
    @GetMapping
    public ResponseEntity<PageResponse<MatchListItem>> list(@RequestParam(required = false) Instant from,
                                                           @RequestParam(defaultValue = "0") @Min(0) int page,
                                                           @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return cached(MATCH_INFO, matchService.listUpcoming(from, page, size));
    }

    /** Most seats sold first. Empty until something is sold. */
    @GetMapping("/top")
    public ResponseEntity<List<TopMatchResponse>> top(@RequestParam(defaultValue = "5") @Min(1) @Max(20) int limit) {
        return cached(MATCH_INFO, topMatches.top(limit));
    }

    @GetMapping("/{matchId}")
    public ResponseEntity<MatchDetailResponse> detail(@PathVariable UUID matchId) {
        return cached(MATCH_INFO, matchService.detail(matchId));
    }

    @GetMapping("/{matchId}/prices")
    public ResponseEntity<MatchPricesResponse> prices(@PathVariable UUID matchId) {
        return cached(PRICES, matchService.prices(matchId));
    }

    private static <T> ResponseEntity<T> cached(Duration maxAge, T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(maxAge).cachePublic()).body(body);
    }
}
