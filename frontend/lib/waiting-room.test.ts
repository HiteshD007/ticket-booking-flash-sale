import { describe, expect, it } from "vitest";
import type { WaitingRoomPlace } from "./api/types";
import { nextPollMs } from "./waiting-room";

const place = (p: Partial<WaitingRoomPlace>): WaitingRoomPlace =>
  ({ state: "WAITING", ahead: 5, waiting: 9, opensAt: null, shoppingUntil: null, pollAfterMs: 10_000, ...p });

describe("nextPollMs", () => {
  it("spreads the requests around what the server asked for", () => {
    expect(nextPollMs(place({}), 0, 0)).toBe(8_000);
    expect(nextPollMs(place({}), 0, 1)).toBe(12_000);
  });
  it("asks right after the shopping time is over, but never in a tight loop", () => {
    const admitted = place({ state: "ADMITTED", shoppingUntil: new Date(3_000).toISOString() });
    expect(nextPollMs(admitted, 0, 0.5)).toBe(3_500);
    expect(nextPollMs(admitted, 60_000, 0.5)).toBe(1_000);
  });
  it("keeps trying after a failure", () => expect(nextPollMs(undefined)).toBe(5_000));
});
