package com.cricket.ticketing.waitingroom.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;

/**
 * @param opensAt   usually the start of the sale. In the past = open at once
 * @param maxActive how many people may pick seats at the same time
 */
public record WaitingRoomRequest(@NotNull Instant opensAt, @Min(1) @Max(100_000) int maxActive) { }
