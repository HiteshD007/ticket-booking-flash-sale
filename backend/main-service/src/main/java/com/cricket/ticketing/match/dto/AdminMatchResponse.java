package com.cricket.ticketing.match.dto;

/** @param editable  teams and time can change: nobody has a live booking yet
 *  @param deletable it was never booked; otherwise it can only be cancelled */
public record AdminMatchResponse(MatchDetailResponse match, MatchPricesResponse prices, boolean editable, boolean deletable) { }
