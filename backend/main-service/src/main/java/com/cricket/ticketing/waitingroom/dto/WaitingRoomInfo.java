package com.cricket.ticketing.waitingroom.dto;

import java.time.Instant;

/** The same for everybody, so it can be cached. opensAt is null when the match has no waiting room. */
public record WaitingRoomInfo(boolean enabled, Instant opensAt) { }
