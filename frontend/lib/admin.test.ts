import { describe, expect, it } from "vitest";
import type { Layout, MatchListItem } from "@/lib/api/types";
import { fromIstInput, toIstInput } from "@/lib/format";
import { atSameTime, filterMatches, groupByDay } from "@/lib/matches";
import { buildStands, countSeats, fromLayout, letters, toLayoutRequest, toPreview } from "@/lib/stadium-draft";

const match = (id: string, startsAt: string, over: Partial<MatchListItem> = {}): MatchListItem => ({
  id, startsAt, homeTeam: "Mumbai", awayTeam: "Chennai", status: "SCHEDULED", stadiumId: "s", stadiumName: "Oval", openDiscountPercent: 0, nextSaleStartsAt: null, ...over,
});

describe("match list", () => {
  const a = match("a", "2027-03-20T14:00:00Z"), b = match("b", "2027-03-20T14:00:00Z", { homeTeam: "Delhi", stadiumName: "Eden", openDiscountPercent: 20 });
  const c = match("c", "2027-03-20T19:00:00Z"); // 00:30 the next day in India
  it("groups by the day in India", () => {
    expect(groupByDay([a, b, c]).map((d) => d.items.map((m) => m.id))).toEqual([["a", "b"], ["c"]]);
  });
  it("searches teams and stadiums, every word", () => {
    const find = (text: string, sale = false) => filterMatches([a, b, c], text, sale).map((m) => m.id);
    expect(find("")).toEqual(["a", "b", "c"]);
    expect(find("chennai EDEN")).toEqual(["b"]);
    expect(find("oval", true)).toEqual([]);
    expect(find(" ", true)).toEqual(["b"]);
  });
  it("finds matches at the same time", () => {
    expect(atSameTime([a, b, c], a).map((m) => m.id)).toEqual(["a", "b"]);
  });
});

it("reads and writes time inputs as India time", () => {
  expect(toIstInput("2027-03-20T19:00:00Z")).toBe("2027-03-21T00:30");
  expect(fromIstInput("2027-03-21T00:30")).toBe("2027-03-20T19:00:00.000Z");
});

describe("stadium draft", () => {
  it("builds a whole layout from four numbers", () => {
    const stands = buildStands(4, 3, 10, 16);
    expect(countSeats(stands)).toBe(1920);
    const req = toLayoutRequest(stands);
    expect(req.stands.map((s) => s.name)).toEqual(["North", "East", "South", "West"]);
    expect(req.stands[0]!.blocks.map((b) => [b.code, b.tier])).toEqual([["NA", "LOWER"], ["NB", "LOWER"], ["NC", "UPPER"]]);
    expect(req.stands[0]!.blocks[0]!.rows.at(-1)).toEqual({ label: "J", seatCount: 16 });
    expect(toPreview(stands).layout.seatCount).toBe(1920);
  });
  it("labels rows after Z", () => {
    expect([0, 25, 26, 51, 52].map(letters)).toEqual(["A", "Z", "AA", "AZ", "BA"]);
  });
  it("keeps rows it can't show, until the numbers change", () => {
    const seat = (number: number, type: "STANDARD" | "VIP") => ({ index: number, number, type, active: true });
    const layout: Layout = { stadiumId: "s", name: "S", layoutVersion: 2, totalCapacity: 3, seatCount: 3, stands: [
      { id: "n", name: "North", gateNumber: null, blocks: [{ id: "b", code: "A", tier: "LOWER", covered: false, rows: [
        { label: "X", seats: [seat(1, "VIP"), seat(2, "STANDARD")] }, { label: "Y", seats: [seat(1, "STANDARD")] }] }] }] };
    const draft = fromLayout(layout);
    expect(countSeats(draft)).toBe(3);
    expect(toLayoutRequest(draft).stands[0]!.blocks[0]!.rows).toEqual([
      { label: "X", seatCount: 2, specialSeats: [{ number: 1, type: "VIP" }] }, { label: "Y", seatCount: 1, specialSeats: [] }]);
    draft[0]!.blocks[0]!.seats = 4;
    expect(countSeats(draft)).toBe(8);
  });
});
