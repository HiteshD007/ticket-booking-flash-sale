package com.cricket.ticketing.booking.service;

import com.cricket.ticketing.booking.dto.CreateBookingRequest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Fingerprint of a checkout request, stored next to its idempotency key.
 * Canonical form (seats sorted, duplicates removed) so [3,1] and [1,3] count as the same request.
 */
final class RequestHasher {

    private RequestHasher() { }

    static String hash(CreateBookingRequest req) {
        String canonical = req.matchId() + "|" + req.seatIndexes().stream().distinct().sorted().toList();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
