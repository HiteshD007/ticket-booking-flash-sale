package com.cricket.ticketing.seat.entity;

import jakarta.persistence.*;

import java.util.UUID;

/** One physical chair. Stored once per stadium, never per match (that's MatchSeatEntity). */
@Entity
@Table(name = "seats",
    uniqueConstraints = @UniqueConstraint(columnNames = {"block_id", "row_label", "seat_number"})
)
public class SeatEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "block_id", nullable = false)
    private BlockEntity block;

    @Column(name = "row_label", nullable = false, length = 10)
    private String rowLabel;

    @Column(name = "seat_number", nullable = false)
    private int seatNumber;

    // D-008: the status payload is 2 bits per seat in a FIXED order, so bit position N = the seat with
    // seat_index N. It must be 0..capacity-1, unique within the stadium, and never change once published
    // (the CDN layout and clients depend on it). The DB enforces this with UNIQUE (stadium_id, seat_index).
    @Column(name = "seat_index", nullable = false)
    private int seatIndex;

    // Denormalized copy of block → stand → stadium, only so the unique constraint above is possible.
    // Set from the block in the constructor, so it can't disagree with it.
    @Column(name = "stadium_id", nullable = false, updatable = false)
    private UUID stadiumId;

    @Enumerated(EnumType.STRING)
    @Column(name = "seat_type", nullable = false, length = 20)
    private SeatType seatType = SeatType.STANDARD;

    // false = permanently removed from the layout (e.g. broken chair). Per-match removal is
    // MatchSeatEntity.Status.BLOCKED instead.
    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    // NOTE (Phase 5): the 2D seat map needs a position. Either store x/y here, or compute it from
    // block geometry + row + seat number. Decide when we build the stadium.

    public enum SeatType { STANDARD, VIP, WHEELCHAIR, RESTRICTED_VIEW }

    protected SeatEntity() { }

    public SeatEntity(BlockEntity block, String rowLabel, int seatNumber, int seatIndex, SeatType seatType) {
        this.block = block;
        this.stadiumId = block.getStand().getStadium().getId();   // stadium must already be saved
        this.rowLabel = rowLabel;
        this.seatNumber = seatNumber;
        this.seatIndex = seatIndex;
        this.seatType = seatType;
    }

    public void deactivate() { this.active = false; }

    public UUID getId() { return id; }
    public BlockEntity getBlock() { return block; }
    public String getRowLabel() { return rowLabel; }
    public int getSeatNumber() { return seatNumber; }
    public int getSeatIndex() { return seatIndex; }
    public UUID getStadiumId() { return stadiumId; }
    public SeatType getSeatType() { return seatType; }
    public boolean isActive() { return active; }
}
