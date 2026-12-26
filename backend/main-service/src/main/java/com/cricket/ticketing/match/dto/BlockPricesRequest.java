package com.cricket.ticketing.match.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Bulk upsert. "All LOWER blocks = ₹X" is a UI helper that sends one item per block (D-013). */
public record BlockPricesRequest(@NotEmpty @Size(max = 1000) @Valid List<Item> prices) {

    public record Item(@NotNull UUID blockId,
                       @NotNull @Positive @Digits(integer = 8, fraction = 2) BigDecimal price) { }
}
