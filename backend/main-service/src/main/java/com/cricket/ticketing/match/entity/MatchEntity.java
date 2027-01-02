package com.cricket.ticketing.match.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "matches")
public class MatchEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    // Cross-module reference (seat module) → plain id, not @ManyToOne (D-011).
    // Keeps modules decoupled so they can split into services later (Phase 7).
    @Column(name = "stadium_id", nullable = false)
    private UUID stadiumId;

    @Column(name = "home_team", nullable = false, length = 100)
    private String homeTeam;

    @Column(name = "away_team", nullable = false, length = 100)
    private String awayTeam;

    // Instant = a point in time in UTC → maps to `timestamptz`. Convert to local time only in the UI.
    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Enumerated(EnumType.STRING)   // STRING, not ORDINAL: reordering the enum won't corrupt data
    @Column(nullable = false, length = 20)
    private Status status = Status.SCHEDULED;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    // NOTE: no "ON_SALE" status. Whether a sale is open is derived from SaleEntity's time window,
    // so it can never drift out of sync with a stored flag.
    public enum Status { SCHEDULED, COMPLETED, CANCELLED }

    protected MatchEntity() { }   // JPA needs a no-arg constructor; protected so app code uses the one below

    public MatchEntity(UUID stadiumId, String homeTeam, String awayTeam, Instant startsAt) {
        this.stadiumId = stadiumId;
        this.homeTeam = homeTeam;
        this.awayTeam = awayTeam;
        this.startsAt = startsAt;
    }

    public void update(String homeTeam, String awayTeam, Instant startsAt) {
        this.homeTeam = homeTeam;
        this.awayTeam = awayTeam;
        this.startsAt = startsAt;
    }

    public void cancel() { this.status = Status.CANCELLED; }

    public UUID getId() { return id; }
    public UUID getStadiumId() { return stadiumId; }
    public String getHomeTeam() { return homeTeam; }
    public String getAwayTeam() { return awayTeam; }
    public Instant getStartsAt() { return startsAt; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}
