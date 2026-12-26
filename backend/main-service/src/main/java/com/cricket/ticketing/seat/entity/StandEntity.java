package com.cricket.ticketing.seat.entity;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "stands",
        uniqueConstraints = @UniqueConstraint(columnNames = {"stadium_id", "name"}))
public class StandEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "stadium_id", nullable = false)
    private StadiumEntity stadium;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "gate_number", length = 20)
    private String gateNumber;

    protected StandEntity() { }

    public StandEntity(StadiumEntity stadium, String name, String gateNumber) {
        this.stadium = stadium;
        this.name = name;
        this.gateNumber = gateNumber;
    }

    public UUID getId() { return id; }
    public StadiumEntity getStadium() { return stadium; }   // LAZY: touching its fields outside a transaction throws
    public String getName() { return name; }
    public String getGateNumber() { return gateNumber; }
}
