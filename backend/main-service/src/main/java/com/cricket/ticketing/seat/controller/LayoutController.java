package com.cricket.ticketing.seat.controller;

import com.cricket.ticketing.seat.dto.LayoutResponse;
import com.cricket.ticketing.seat.service.LayoutService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/stadiums")
public class LayoutController {

    private final LayoutService layoutService;

    public LayoutController(LayoutService layoutService) {
        this.layoutService = layoutService;
    }

    /**
     * `v` is the layout version from the match details, so each version has its own URL. Its content never
     * changes, so browsers and the CDN may keep it for a year without re-checking (D-008).
     * Any other `v` (or none) gets the current layout but must not be cached: that URL's content can change.
     */
    @GetMapping("/{stadiumId}/layout")
    public ResponseEntity<LayoutResponse> layout(@PathVariable UUID stadiumId, @RequestParam(required = false) Integer v) {
        LayoutResponse layout = layoutService.getLayout(stadiumId);
        CacheControl cache = v != null && v == layout.layoutVersion()
                ? CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable()
                : CacheControl.noStore();
        return ResponseEntity.ok().cacheControl(cache).body(layout);
    }
}
