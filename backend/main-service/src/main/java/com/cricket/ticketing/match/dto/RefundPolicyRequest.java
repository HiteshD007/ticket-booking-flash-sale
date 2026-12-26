package com.cricket.ticketing.match.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Replaces the whole policy. Must include a 0-hour tier, so every cancellation time matches one tier. */
public record RefundPolicyRequest(@NotEmpty @Size(max = 20) @Valid List<RefundTier> tiers) {
}
