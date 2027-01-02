package com.cricket.ticketing.waitingroom.dto;

import java.time.Instant;

/** opensAt and maxActive are null without a waiting room. */
public record AdminWaitingRoomResponse(boolean enabled, Instant opensAt, Integer maxActive) { }
