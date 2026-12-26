package com.cricket.ticketing.match.controller;

import com.cricket.ticketing.match.dto.*;
import com.cricket.ticketing.match.service.MatchAdminService;
import jakarta.validation.Valid;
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

    public AdminMatchController(MatchAdminService adminService) {
        this.adminService = adminService;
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

    @PutMapping("/{matchId}/refund-policy")
    public List<RefundTier> setRefundPolicy(@PathVariable UUID matchId, @Valid @RequestBody RefundPolicyRequest req) {
        return adminService.setRefundPolicy(matchId, req);
    }
}
