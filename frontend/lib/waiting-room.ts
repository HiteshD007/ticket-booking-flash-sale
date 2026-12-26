import type { WaitingRoomPlace } from "./api/types";

/**
 * When to ask for our place again. The server says how often; we spread it by ±20%, or everyone who joined at the
 * same moment would also ask at the same moment. An admitted user also asks right when the time is up.
 */
export function nextPollMs(place: WaitingRoomPlace | undefined, now = Date.now(), random = Math.random()): number {
  if (!place) return 5_000; // the last request failed
  const wait = Math.round(place.pollAfterMs * (0.8 + 0.4 * random));
  if (!place.shoppingUntil) return wait;
  return Math.max(1_000, Math.min(wait, new Date(place.shoppingUntil).getTime() - now + 500));
}
