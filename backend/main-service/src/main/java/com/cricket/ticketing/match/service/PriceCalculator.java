package com.cricket.ticketing.match.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * finalPrice = basePrice × (100 − discount%) / 100, rounded to paise (2 dp, HALF_UP).
 * One place for the rule: the prices endpoint now and the checkout snapshot (Phase 3) must agree to the paisa.
 * BigDecimal, never double: 0.1 + 0.2 != 0.3 in floating point.
 */
public final class PriceCalculator {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private PriceCalculator() { }

    public static BigDecimal finalPrice(BigDecimal basePrice, int discountPercent) {
        if (discountPercent < 0 || discountPercent > 100) {
            throw new IllegalArgumentException("discountPercent must be 0–100: " + discountPercent);
        }
        return basePrice.multiply(BigDecimal.valueOf(100L - discountPercent))
                .divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }
}
