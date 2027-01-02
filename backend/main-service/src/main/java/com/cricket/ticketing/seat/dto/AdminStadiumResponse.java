package com.cricket.ticketing.seat.dto;

import com.cricket.ticketing.seat.entity.StadiumEntity;

import java.util.UUID;

/** hasMatches = the layout is frozen and the stadium can't be deleted. */
public record AdminStadiumResponse(UUID id, String name, String country, String state,
                                   int totalCapacity, int layoutVersion, boolean hasMatches) {

    public static AdminStadiumResponse from(StadiumEntity s, boolean hasMatches) {
        return new AdminStadiumResponse(s.getId(), s.getName(), s.getCountry(), s.getState(),
                s.getTotalCapacity(), s.getLayoutVersion(), hasMatches);
    }
}
