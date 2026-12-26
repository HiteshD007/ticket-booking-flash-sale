package com.cricket.ticketing.waitingroom.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "waiting_rooms")
public class WaitingRoomEntity {

    @Id
    @Column(name = "match_id")   // one room per match, so the match id is the key
    private UUID matchId;

    @Column(name = "opens_at", nullable = false)
    private Instant opensAt;

    @Column(name = "max_active", nullable = false)
    private int maxActive;

    protected WaitingRoomEntity() { }

    public WaitingRoomEntity(UUID matchId, Instant opensAt, int maxActive) {
        this.matchId = matchId;
        this.opensAt = opensAt;
        this.maxActive = maxActive;
    }

    public UUID getMatchId() { return matchId; }
    public Instant getOpensAt() { return opensAt; }
    public int getMaxActive() { return maxActive; }
}
