import { describe, expect, it } from "vitest";
import { ApiError } from "@/lib/api/client";
import type { LayoutBlock, LayoutStand, Sale, Tier } from "@/lib/api/types";
import { createCheckoutKeys } from "@/lib/checkout-key";
import { formatCountdown, formatDayParts, splitDuration } from "@/lib/format";
import { placeBlocks, placeSeats } from "@/lib/seats/geometry";
import { seatPrice } from "@/lib/seats/pricing";
import { SETTLE_MS, createRecentChanges, reconnectDelay } from "@/lib/seats/live";
import { SeatStatus, countAvailable, statusAt, withChanges } from "@/lib/seats/status";

const block = (code: string, tier: Tier, rowSizes: number[]): LayoutBlock => ({
  id: code, code, tier, covered: false,
  rows: rowSizes.map((n, r) => ({
    label: String.fromCharCode(65 + r),
    seats: Array.from({ length: n }, (_, i) => ({ index: i, number: i + 1, type: "STANDARD" as const, active: true })),
  })),
});
const sale = (discountPercent: number, over: Partial<Sale> = {}): Sale => ({
  id: "s", name: "s", startsAt: "", endsAt: "", openNow: true, discountPercent, scope: "ALL", blockIds: [], seatIndexes: [], ...over,
});

describe("seat status", () => {
  // Seat 0 is the LOWEST two bits: 0b11_10_01_00 = available, held, booked, blocked.
  const buf = new Uint8Array([0b11100100, 0b00000001]);
  it("decodes in seat_index order, across bytes", () => {
    expect([0, 1, 2, 3, 4, 5].map((i) => statusAt(buf, i))).toEqual([0, 1, 2, 3, 1, 0]);
  });
  it("never shows an unknown seat as free", () => expect(statusAt(buf, 8)).toBe(SeatStatus.BLOCKED));
  it("applies live changes without touching the original", () => {
    const next = withChanges(buf, { AVAILABLE: [1, 3], BOOKED: [5], HELD: [999] }); // 999: out of range, ignored
    expect([0, 1, 2, 3, 4, 5].map((i) => statusAt(next, i))).toEqual([0, 0, 2, 0, 1, 2]);
    expect(statusAt(buf, 1)).toBe(SeatStatus.HELD);
  });
  it("counts available seats", () => expect(countAvailable(buf, [0, 1, 5, 6])).toBe(3));
});

describe("live updates", () => {
  it("puts recent changes back on an older loaded status, newest last, and forgets old ones", () => {
    let now = 0;
    const recent = createRecentChanges(() => now);
    recent.add({ HELD: [0] });
    now = SETTLE_MS;
    recent.add({ HELD: [1] });
    recent.add({ BOOKED: [1] });
    expect([0, 1].map((i) => statusAt(recent.applyTo(new Uint8Array(1)), i))).toEqual([1, 2]);
    now = 2 * SETTLE_MS;
    expect([0, 1].map((i) => statusAt(recent.applyTo(new Uint8Array(1)), i))).toEqual([0, 2]);
  });
  it("spreads reconnects and caps the wait", () => {
    expect(reconnectDelay(0, 0)).toBe(500);
    expect(reconnectDelay(0, 1)).toBe(1_500);
    expect(reconnectDelay(50, 1)).toBe(30_500);
  });
});

describe("seatPrice", () => {
  it("uses the best sale that covers the seat", () => {
    const sales = [sale(10), sale(40, { scope: "BLOCKS", blockIds: ["B"] }), sale(60, { scope: "SEATS", seatIndexes: [3] })];
    expect(seatPrice(1000, sales, "A", 1)).toEqual({ discountPercent: 10, finalPrice: 900 });
    expect(seatPrice(1000, sales, "B", 1).finalPrice).toBe(600);
    expect(seatPrice(1000, sales, "B", 3).finalPrice).toBe(400);
  });
  it("rounds half up to the paisa like the backend", () => {
    expect(seatPrice(0.5, [sale(1)], "A", 0).finalPrice).toBe(0.5); // 0.495
    expect(seatPrice(1.1, [], "A", 0).finalPrice).toBe(1.1);
    expect(seatPrice(333.33, [sale(15)], "A", 0).finalPrice).toBe(283.33);
  });
});

describe("geometry", () => {
  it("places every block once, none on top of another", () => {
    const stands: LayoutStand[] = Array.from({ length: 5 }, (_, s) => ({
      id: `S${s}`, name: `S${s}`, gateNumber: null,
      blocks: [block(`L1${s}`, "LOWER", [2]), block(`L2${s}`, "LOWER", [2]), block(`U${s}`, "UPPER", [2])],
    }));
    const { blocks, halfWidth, halfHeight } = placeBlocks(stands);
    expect(blocks).toHaveLength(15);
    expect(new Set(blocks.map((b) => `${b.labelX},${b.labelY}`)).size).toBe(15);
    expect(blocks.every((b) => Math.abs(b.labelX) < halfWidth && Math.abs(b.labelY) < halfHeight && !b.path.includes("NaN"))).toBe(true);
  });
  it("leaves no empty ring when only one stand has a tier", () => {
    const stand = (id: string, outerTier: Tier): LayoutStand => ({ id, name: id, gateNumber: null, blocks: [block(`${id}1`, "LOWER", [2]), block(`${id}2`, outerTier, [2])] });
    const { blocks } = placeBlocks([stand("N", "UPPER"), stand("S", "HOSPITALITY")]); // opposite each other
    const y = (code: string) => Math.abs(blocks.find((b) => b.block.code === code)!.labelY);
    expect(y("N2")).toBeCloseTo(y("S2"));
  });
  it("centres rows of different lengths", () => {
    const { rows } = placeSeats(block("A", "LOWER", [3, 6]));
    for (const row of rows) expect(row.seats.reduce((sum, s) => sum + s.x, 0)).toBeCloseTo(0);
  });
});

describe("checkout keys", () => {
  const make = () => { let n = 0; return createCheckoutKeys(() => `k${++n}`); };
  it("reuses the key when the outcome is unclear", () => {
    const keys = make();
    expect(keys.keyFor([1, 2])).toBe("k1");
    keys.settle(new ApiError(0, "NETWORK", ""));
    keys.settle(new ApiError(503, "HOLDS_UNAVAILABLE", ""));
    expect(keys.keyFor([2, 1])).toBe("k1"); // order doesn't matter
  });
  it("starts a new attempt after a clear answer or when the seats change", () => {
    const keys = make();
    keys.keyFor([1]);
    expect(keys.keyFor([1, 2])).toBe("k2");
    keys.settle(new ApiError(409, "SEATS_UNAVAILABLE", ""));
    expect(keys.keyFor([1, 2])).toBe("k3");
    keys.settle();
    expect(keys.keyFor([1, 2])).toBe("k4");
  });
});

it("formats the countdown", () => {
  expect([600_000, 61_000, 500, -5].map(formatCountdown)).toEqual(["10:00", "1:01", "0:01", "0:00"]);
});

it("splits long waits into days, hours, minutes and seconds", () => {
  expect(splitDuration(((2 * 24 + 3) * 3600 + 4 * 60 + 5) * 1000)).toEqual({ days: 2, hours: 3, minutes: 4, seconds: 5 });
  expect(splitDuration(-1)).toEqual({ days: 0, hours: 0, minutes: 0, seconds: 0 });
});

it("takes the date in India, not in UTC", () => {
  expect(formatDayParts("2027-03-20T20:00:00Z")).toMatchObject({ weekday: "Sun", day: "21" });
});
