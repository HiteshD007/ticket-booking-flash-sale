package com.cricket.ticketing.match.entity;

import jakarta.persistence.*;

import java.util.UUID;

/**
 * One row of a match's refund policy (D-003, R5). Stored as data so an admin can change it without a deploy.
 * Example for one match: (168h → 90%), (48h → 50%), (0h → 0%).
 * Rule: pick the tier with the largest min_hours_before_start that is ≤ hours left until the match.
 */
@Entity
@Table(name = "refund_policy_tiers",
        uniqueConstraints = @UniqueConstraint(columnNames = {"match_id", "min_hours_before_start"}))
public class RefundPolicyTierEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "match_id", nullable = false)
    private MatchEntity match;

    @Column(name = "min_hours_before_start", nullable = false)
    private int minHoursBeforeStart;

    @Column(name = "refund_percent", nullable = false)   // 0–100, CHECK in migration
    private int refundPercent;

    protected RefundPolicyTierEntity() { }

    public RefundPolicyTierEntity(MatchEntity match, int minHoursBeforeStart, int refundPercent) {
        this.match = match;
        this.minHoursBeforeStart = minHoursBeforeStart;
        this.refundPercent = refundPercent;
    }

    public UUID getId() { return id; }
    public MatchEntity getMatch() { return match; }
    public int getMinHoursBeforeStart() { return minHoursBeforeStart; }
    public int getRefundPercent() { return refundPercent; }
}
