package com.cricket.ticketing.waitingroom.dto;

import java.time.Instant;

/**
 * @param ahead         people in front; null before the room opens, because the random order isn't fixed until then
 * @param waiting       everybody in the queue
 * @param shoppingUntil only when ADMITTED: check out before this
 * @param pollAfterMs   when to ask again. The server decides, so it can slow a big crowd down
 */
public record WaitingRoomPlace(State state, Long ahead, long waiting, Instant opensAt, Instant shoppingUntil, long pollAfterMs) {

    /** NO_ROOM = go ahead, this match doesn't need a queue. */
    public enum State { NO_ROOM, NOT_JOINED, WAITING, ADMITTED }
}
