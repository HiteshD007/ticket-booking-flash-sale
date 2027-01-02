package com.cricket.ticketing.match.controller;

import com.cricket.ticketing.common.api.PageResponse;
import com.cricket.ticketing.match.dto.*;
import com.cricket.ticketing.match.service.MatchAdminService;
import com.cricket.ticketing.match.service.MatchService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.List;
import java.util.UUID;

/** Needs role ADMIN (SecurityConfig). */
@RestController
@RequestMapping("/api/v1/admin/matches")
public class AdminMatchController {

    private final MatchAdminService adminService;
    private final MatchService matchService;

    public AdminMatchController(MatchAdminService adminService, MatchService matchService) {
        this.adminService = adminService;
        this.matchService = matchService;
    }

    /** Upcoming (soonest first) or past (latest first), in every status. Never cached, unlike the public list. */
    @GetMapping
    public PageResponse<MatchListItem> list(@RequestParam(defaultValue = "false") boolean past,
                                            @RequestParam(defaultValue = "0") @Min(0) int page,
                                            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return matchService.listForAdmin(past, page, size);
    }

    @GetMapping("/{matchId}")
    public AdminMatchResponse get(@PathVariable UUID matchId) {
        return adminService.get(matchId);
    }

    @PutMapping("/{matchId}")
    public MatchDetailResponse update(@PathVariable UUID matchId, @Valid @RequestBody UpdateMatchRequest req) {
        return adminService.update(matchId, req);
    }

    /** 409 once it was booked. */
    @DeleteMapping("/{matchId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID matchId) {
        adminService.delete(matchId);
    }

    /** Everyone who paid gets all of it back. Can't be undone. */
    @PostMapping("/{matchId}/cancel")
    public MatchDetailResponse cancel(@PathVariable UUID matchId) {
        return adminService.cancel(matchId);
    }

    @PostMapping
    public ResponseEntity<MatchDetailResponse> create(@Valid @RequestBody CreateMatchRequest req) {
        MatchDetailResponse created = adminService.create(req);
        var location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/v1/matches/{id}").buildAndExpand(created.id()).toUri();
        return ResponseEntity.created(location).body(created);
    }

    @PutMapping("/{matchId}/block-prices")
    public MatchPricesResponse setBlockPrices(@PathVariable UUID matchId, @Valid @RequestBody BlockPricesRequest req) {
        return adminService.setBlockPrices(matchId, req);
    }

    @PostMapping("/{matchId}/sales")
    public ResponseEntity<SaleResponse> createSale(@PathVariable UUID matchId, @Valid @RequestBody CreateSaleRequest req) {
        SaleResponse sale = adminService.createSale(matchId, req);
        return ResponseEntity.status(201).body(sale);
    }

    @PutMapping("/{matchId}/sales/{saleId}")
    public SaleResponse updateSale(@PathVariable UUID matchId, @PathVariable UUID saleId, @Valid @RequestBody CreateSaleRequest req) {
        return adminService.updateSale(matchId, saleId, req);
    }

    @DeleteMapping("/{matchId}/sales/{saleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSale(@PathVariable UUID matchId, @PathVariable UUID saleId) {
        adminService.deleteSale(matchId, saleId);
    }

    @PutMapping("/{matchId}/refund-policy")
    public List<RefundTier> setRefundPolicy(@PathVariable UUID matchId, @Valid @RequestBody RefundPolicyRequest req) {
        return adminService.setRefundPolicy(matchId, req);
    }
}
