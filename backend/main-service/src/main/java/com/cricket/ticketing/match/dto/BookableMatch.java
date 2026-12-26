package com.cricket.ticketing.match.dto;

import java.time.Instant;
import java.util.UUID;

/** What the booking module needs to know about a match it's about to book. */
public record BookableMatch(UUID id, UUID stadiumId, Instant startsAt) {
}
