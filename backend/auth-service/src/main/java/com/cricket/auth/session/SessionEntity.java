package com.cricket.auth.session;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "sessions")
class SessionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "token_hash", nullable = false)
    private byte[] tokenHash;

    @Column(name = "previous_hash")
    private byte[] previousHash;

    @Column(name = "rotated_at", nullable = false)
    private Instant rotatedAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    protected SessionEntity() { }

    SessionEntity(UUID userId, byte[] tokenHash, Instant now, Instant expiresAt) {
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.rotatedAt = now;
        this.expiresAt = expiresAt;
    }

    void rotate(byte[] newHash, Instant now, Instant newExpiry) {
        previousHash = tokenHash;
        tokenHash = newHash;
        rotatedAt = now;
        expiresAt = newExpiry;
    }

    UUID getId() { return id; }
    UUID getUserId() { return userId; }
    byte[] getTokenHash() { return tokenHash; }
    byte[] getPreviousHash() { return previousHash; }
    Instant getRotatedAt() { return rotatedAt; }
    Instant getExpiresAt() { return expiresAt; }
}
