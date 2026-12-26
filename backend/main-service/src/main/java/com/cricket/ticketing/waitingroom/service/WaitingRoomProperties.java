package com.cricket.ticketing.waitingroom.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param shoppingTime how long an admitted user may pick seats
 * @param grace        a place is given away after this long without a sign of life. Over a minute, because browsers
 *                     let a page in the background ask only once a minute
 */
@ConfigurationProperties("waiting-room")
record WaitingRoomProperties(@DefaultValue("5m") Duration shoppingTime, @DefaultValue("90s") Duration grace) { }
