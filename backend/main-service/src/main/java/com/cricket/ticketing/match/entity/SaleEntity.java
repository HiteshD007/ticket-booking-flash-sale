package com.cricket.ticketing.match.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * A flash sale for one match (A3). Dynamic coverage (D-020): all seats, some blocks, or specific seats.
 * Sales may overlap in time; a seat covered by several open sales gets the best discount.
 */
@Entity
@Table(name = "sales")
public class SaleEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    // Same module → a real relation is fine. LAZY: the default for @ManyToOne is EAGER,
    // which loads the match on every sale query (N+1 risk).
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "match_id", nullable = false)
    private MatchEntity match;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    // 0–100. Range enforced by a DB CHECK constraint in the migration, not by @Size/@Min here:
    // Bean Validation belongs on request DTOs; the DB is the final guard.
    @Column(name = "discount_percent", nullable = false)
    private int discountPercent;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Scope scope = Scope.ALL;

    // @ElementCollection: a set of plain values stored in a child table, with no entity of its own.
    // Block ids are cross-module (seat module) → plain UUIDs (D-011). LAZY by default.
    @ElementCollection
    @CollectionTable(name = "sale_blocks", joinColumns = @JoinColumn(name = "sale_id"))
    @Column(name = "block_id")
    private Set<UUID> blockIds = new HashSet<>();

    @ElementCollection
    @CollectionTable(name = "sale_seats", joinColumns = @JoinColumn(name = "sale_id"))
    @Column(name = "seat_index")
    private Set<Integer> seatIndexes = new HashSet<>();

    public enum Scope { ALL, BLOCKS, SEATS }

    protected SaleEntity() { }

    public SaleEntity(MatchEntity match, String name, Instant startsAt, Instant endsAt, int discountPercent) {
        this(match, name, startsAt, endsAt, discountPercent, Scope.ALL, Set.of(), Set.of());
    }

    public SaleEntity(MatchEntity match, String name, Instant startsAt, Instant endsAt, int discountPercent,
                      Scope scope, Set<UUID> blockIds, Set<Integer> seatIndexes) {
        this.match = match;
        update(name, startsAt, endsAt, discountPercent, scope, blockIds, seatIndexes);
    }

    /** Bookings keep the price they were made at; only new checkouts see the change. */
    public final void update(String name, Instant startsAt, Instant endsAt, int discountPercent,
                             Scope scope, Set<UUID> blockIds, Set<Integer> seatIndexes) {
        this.name = name;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.discountPercent = discountPercent;
        this.scope = scope;
        this.blockIds = new HashSet<>(blockIds);
        this.seatIndexes = new HashSet<>(seatIndexes);
    }

    public boolean isOpenAt(Instant now) {
        return !now.isBefore(startsAt) && now.isBefore(endsAt);   // [startsAt, endsAt)
    }

    /** Does this sale's discount apply to that seat? (Time is checked separately with isOpenAt.) */
    public boolean covers(UUID blockId, int seatIndex) {
        return switch (scope) {
            case ALL -> true;
            case BLOCKS -> blockIds.contains(blockId);
            case SEATS -> seatIndexes.contains(seatIndex);
        };
    }

    /** Covers every seat of the block? True for ALL and for BLOCKS containing it (used for per-block display prices). */
    public boolean coversWholeBlock(UUID blockId) {
        return scope == Scope.ALL || (scope == Scope.BLOCKS && blockIds.contains(blockId));
    }

    public UUID getId() { return id; }
    public MatchEntity getMatch() { return match; }
    public String getName() { return name; }
    public Instant getStartsAt() { return startsAt; }
    public Instant getEndsAt() { return endsAt; }
    public int getDiscountPercent() { return discountPercent; }
    public Scope getScope() { return scope; }
    public Set<UUID> getBlockIds() { return Set.copyOf(blockIds); }
    public Set<Integer> getSeatIndexes() { return Set.copyOf(seatIndexes); }
}
