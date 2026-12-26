package com.cricket.ticketing.match.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PriceCalculatorTest {

    @Test
    void appliesDiscountAndRoundsToPaise() {
        assertThat(PriceCalculator.finalPrice(new BigDecimal("1500.00"), 20)).isEqualByComparingTo("1200.00");
        assertThat(PriceCalculator.finalPrice(new BigDecimal("999.99"), 15)).isEqualByComparingTo("849.99"); // 849.9915
        assertThat(PriceCalculator.finalPrice(new BigDecimal("0.05"), 50)).isEqualByComparingTo("0.03");     // 0.025 → HALF_UP
    }

    @Test
    void zeroAndFullDiscount() {
        assertThat(PriceCalculator.finalPrice(new BigDecimal("800"), 0)).isEqualByComparingTo("800.00");
        assertThat(PriceCalculator.finalPrice(new BigDecimal("800"), 100)).isEqualByComparingTo("0.00");
    }

    @Test
    void rejectsOutOfRangeDiscount() {
        assertThatThrownBy(() -> PriceCalculator.finalPrice(BigDecimal.TEN, 101)).isInstanceOf(IllegalArgumentException.class);
    }
}
