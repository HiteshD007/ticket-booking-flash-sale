package com.cricket.ticketing.seat.entity;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "stadiums")
public class StadiumEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 150)
    private String name;

    @Column(nullable = false, length = 100)
    private String country;

    @Column(length = 100)
    private String state;

    // A stored copy of count(active seats). Fine for display, but the seats table is the truth:
    // recomputed on every layout import (onLayoutImported), so it can't drift. 0 until the first import.
    @Column(name = "total_capacity", nullable = false)
    private int totalCapacity;

    // Bumped on every layout import. The layout URL carries it (?v=N), so the CDN can cache each
    // version for days and a new import is a new URL (no cache purge needed, D-008).
    @Column(name = "layout_version", nullable = false)
    private int layoutVersion = 1;

    protected StadiumEntity() { }

    public StadiumEntity(String name, String country, String state, int totalCapacity) {
        this.name = name;
        this.country = country;
        this.state = state;
        this.totalCapacity = totalCapacity;
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getCountry() { return country; }
    public String getState() { return state; }
    public int getTotalCapacity() { return totalCapacity; }
    public int getLayoutVersion() { return layoutVersion; }

    public void update(String name, String country, String state) {
        if (!name.equals(this.name)) layoutVersion++;   // the layout response contains the name and is cached for a year
        this.name = name;
        this.country = country;
        this.state = state;
    }

    public void onLayoutImported(int activeSeatCount) {
        this.totalCapacity = activeSeatCount;
        this.layoutVersion++;
    }
}
