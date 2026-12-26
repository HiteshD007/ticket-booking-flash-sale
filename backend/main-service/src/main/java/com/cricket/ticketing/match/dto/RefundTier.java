package com.cricket.ticketing.match.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/** Request and response: "cancelled at least minHoursBeforeStart before the match → refundPercent back". */
public record RefundTier(@Min(0) int minHoursBeforeStart, @Min(0) @Max(100) int refundPercent) {
}
