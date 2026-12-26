package com.cricket.ticketing.seat.entity;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "blocks",
        uniqueConstraints = @UniqueConstraint(columnNames = {"stand_id", "block_code"}))
public class BlockEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "stand_id", nullable = false)
    private StandEntity stand;

    // Pricing is per block per match (D-013), so prices differ across tiers *and* within a tier.
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Tier tier;

    @Column(name = "block_code", nullable = false, length = 20)
    private String blockCode;

    // primitive boolean: can't be null, so there are only two states (Boolean allows a third, null).
    // Field named "covered", not "isCovered": the getter becomes isCovered(), not the awkward getIsCovered().
    @Column(name = "is_covered", nullable = false)
    private boolean covered;

    public enum Tier { LOWER, UPPER, HOSPITALITY, CORPORATE_BOX }

    protected BlockEntity() { }

    public BlockEntity(StandEntity stand, Tier tier, String blockCode, boolean covered) {
        this.stand = stand;
        this.tier = tier;
        this.blockCode = blockCode;
        this.covered = covered;
    }

    public UUID getId() { return id; }
    public StandEntity getStand() { return stand; }
    public Tier getTier() { return tier; }
    public String getBlockCode() { return blockCode; }
    public boolean isCovered() { return covered; }
}
