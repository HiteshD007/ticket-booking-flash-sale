import type { LayoutRequest } from "./api/admin";
import type { Layout, LayoutStand, Tier } from "./api/types";

/** What the stadium form edits: numbers per block instead of single seats. `key` is only for React. */
export interface BlockDraft {
  key: string; code: string; tier: Tier; covered: boolean; rows: number; seats: number;
  /** Rows made outside this form (different lengths, special seats). Sent back untouched unless the numbers change. */
  custom?: { rows: number; seats: number; list: LayoutRequest["stands"][number]["blocks"][number]["rows"] };
}
export interface StandDraft { key: string; name: string; gate: string; blocks: BlockDraft[] }

export const TIERS: Tier[] = ["LOWER", "UPPER", "HOSPITALITY", "CORPORATE_BOX"];
export const MAX_SEATS = 200_000; // LayoutService refuses more

let keys = 0;
const newKey = () => `k${++keys}`;
/** 0 → A, 25 → Z, 26 → AA, like the columns of a spreadsheet. */
export function letters(i: number): string {
  return i < 26 ? String.fromCharCode(65 + i) : letters(Math.floor(i / 26) - 1) + letters(i % 26);
}

export function newBlock(stand: string, index: number, rows: number, seats: number, tier: Tier = "LOWER"): BlockDraft {
  return { key: newKey(), code: `${stand.trim().charAt(0).toUpperCase() || "S"}${letters(index)}`, tier, covered: tier !== "LOWER", rows, seats };
}

const COMPASS = ["North", "East", "South", "West"];

export function buildStands(stands: number, blocks: number, rows: number, seats: number): StandDraft[] {
  return Array.from({ length: stands }, (_, s) => {
    const name = stands <= 4 ? COMPASS[s]! : `Stand ${s + 1}`;
    return {
      key: newKey(), name, gate: `G${s + 1}`,
      // The last block of each stand goes on top, as in the demo ground.
      blocks: Array.from({ length: blocks }, (_, b) => newBlock(name, b, rows, seats, b > 0 && b === blocks - 1 ? "UPPER" : "LOWER")),
    };
  });
}

export const countSeats = (stands: StandDraft[]) => stands.reduce((sum, s) => sum + s.blocks.reduce((n, b) => n + seatsIn(b), 0), 0);

const keepsCustom = (b: BlockDraft) => b.custom && b.custom.rows === b.rows && b.custom.seats === b.seats ? b.custom.list : undefined;
const seatsIn = (b: BlockDraft) => keepsCustom(b)?.reduce((n, r) => n + r.seatCount, 0) ?? b.rows * b.seats;

export function toLayoutRequest(stands: StandDraft[]): LayoutRequest {
  return { stands: stands.map((s) => ({
    name: s.name.trim(), gateNumber: s.gate.trim() || null,
    blocks: s.blocks.map((b) => ({
      code: b.code.trim(), tier: b.tier, covered: b.covered,
      rows: keepsCustom(b) ?? Array.from({ length: b.rows }, (_, r) => ({ label: letters(r), seatCount: b.seats })),
    })),
  })) };
}

export function fromLayout(layout: Layout): StandDraft[] {
  return layout.stands.map((s) => ({
    key: newKey(), name: s.name, gate: s.gateNumber ?? "",
    blocks: s.blocks.map((b) => {
      const rows = b.rows.length, seats = Math.max(...b.rows.map((r) => r.seats.length));
      const list = b.rows.map((r) => ({
        label: r.label, seatCount: r.seats.length,
        specialSeats: r.seats.filter((x) => x.type !== "STANDARD").map((x) => ({ number: x.number, type: x.type })),
      }));
      return { key: newKey(), code: b.code, tier: b.tier, covered: b.covered, rows, seats, custom: { rows, seats, list } };
    }),
  }));
}

/** For the map preview, which draws blocks and doesn't look at the seats. */
export function toPreview(stands: StandDraft[]): { layout: Layout; seats: Map<string, number> } {
  const list: LayoutStand[] = stands.map((s) => ({
    id: s.key, name: s.name, gateNumber: s.gate,
    blocks: s.blocks.map((b) => ({ id: b.key, code: b.code, tier: b.tier, covered: b.covered, rows: [] })),
  }));
  const total = countSeats(stands);
  return {
    layout: { stadiumId: "", name: "", layoutVersion: 0, totalCapacity: total, seatCount: total, stands: list },
    seats: new Map(stands.flatMap((s) => s.blocks.map((b) => [b.key, seatsIn(b)] as const))),
  };
}
