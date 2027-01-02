package com.cricket.ticketing.match.service;

import java.util.UUID;

/**
 * What the match module must know about bookings before it changes a match. The booking module implements it, so
 * the dependency still points booking → match (D-011).
 */
public interface MatchBookings {

    /** Somebody is in checkout or has a ticket. */
    boolean hasLive(UUID matchId);

    /** Any booking at all, also expired or cancelled ones. */
    boolean hasAny(UUID matchId);
}
