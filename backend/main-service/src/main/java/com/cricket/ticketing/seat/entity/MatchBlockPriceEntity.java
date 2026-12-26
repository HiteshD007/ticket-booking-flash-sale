package com.cricket.ticketing.seat.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Base price of every seat in one block for one match (D-013). Price varies by tier automatically,
 * because each block belongs to exactly one tier. ~100 rows per match instead of 60K on match_seats.
 * Final price = this − active sale discount, snapshotted on booking_seats at checkout.
 */
@Entity
@Table(name = "match_block_prices",
        uniqueConstraints = @UniqueConstraint(columnNames = {"match_id", "block_id"}))
public class MatchBlockPriceEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "match_id", nullable = false)   // cross-module → id only (D-011)
    private UUID matchId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "block_id", nullable = false)
    private BlockEntity block;

    // > 0 enforced by a DB CHECK in the migration
    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal price;

    // NOTE: every block of the match's stadium needs a row before the sale opens, or its seats have
    // no price. Check it when a match is published (service rule, Phase 1).

    protected MatchBlockPriceEntity() { }

    public MatchBlockPriceEntity(UUID matchId, BlockEntity block, BigDecimal price) {
        this.matchId = matchId;
        this.block = block;
        this.price = price;
    }

    public void changePrice(BigDecimal newPrice) { this.price = newPrice; }   // safe: paid prices are snapshotted on booking_seats

    public UUID getId() { return id; }
    public UUID getMatchId() { return matchId; }
    public BlockEntity getBlock() { return block; }
    public BigDecimal getPrice() { return price; }
}
