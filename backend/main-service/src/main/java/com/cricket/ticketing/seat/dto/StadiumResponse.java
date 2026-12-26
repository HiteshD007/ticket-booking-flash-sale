package com.cricket.ticketing.seat.dto;

import com.cricket.ticketing.seat.entity.StadiumEntity;

import java.util.UUID;

/** Also the seat module's public view of a stadium for other modules (match), so they never see the entity. */
public record StadiumResponse(UUID id, String name, String country, String state,
                              int totalCapacity, int layoutVersion) {

    public static StadiumResponse from(StadiumEntity s) {
        return new StadiumResponse(s.getId(), s.getName(), s.getCountry(), s.getState(),
                s.getTotalCapacity(), s.getLayoutVersion());
    }
}
