import type { LayoutBlock, LayoutStand, Tier } from "@/lib/api/types";

/**
 * Positions are calculated here, not stored (D-024): stands share the oval equally, in layout order; within a
 * stand, each tier it has is a ring and its blocks split the ring equally. Schematic, but works for any layout.
 */
const RINGS: Tier[] = ["LOWER", "HOSPITALITY", "CORPORATE_BOX", "UPPER"]; // pitch side first
const INNER = 170;
const RING_DEPTH = 80;
const RING_GAP = 8;
const SQUASH = 0.82; // height / width of the oval
const STAND_GAP = 5; // degrees
const BLOCK_GAP = 1;

export interface PlacedBlock { block: LayoutBlock; stand: LayoutStand; path: string; labelX: number; labelY: number }
export interface PlacedStand { id: string; name: string; labelX: number; labelY: number }
export interface Overview { blocks: PlacedBlock[]; stands: PlacedStand[]; halfWidth: number; halfHeight: number }

/** Rounded: the server and the browser must print identical numbers, and long decimals only bloat the DOM. */
const round = (n: number) => Math.round(n * 10) / 10;

function point(radius: number, degrees: number) {
  const rad = (degrees * Math.PI) / 180;
  return { x: round(radius * Math.cos(rad)), y: round(radius * SQUASH * Math.sin(rad)) };
}

function wedge(r0: number, r1: number, from: number, to: number): string {
  const [a, b, c, d] = [point(r1, from), point(r1, to), point(r0, to), point(r0, from)];
  const large = to - from > 180 ? 1 : 0;
  const ry = (r: number) => round(r * SQUASH);
  return `M${a.x} ${a.y}A${r1} ${ry(r1)} 0 ${large} 1 ${b.x} ${b.y}L${c.x} ${c.y}A${r0} ${ry(r0)} 0 ${large} 0 ${d.x} ${d.y}Z`;
}

export function placeBlocks(stands: LayoutStand[]): Overview {
  // Per stand, not per stadium: a tier only one stand has would otherwise leave an empty ring in all the others.
  const tiersOf = (stand: LayoutStand) => RINGS.filter((t) => stand.blocks.some((b) => b.tier === t));
  const outer = INNER + Math.max(1, ...stands.map((s) => tiersOf(s).length)) * (RING_DEPTH + RING_GAP);
  const span = 360 / Math.max(1, stands.length);
  const blocks: PlacedBlock[] = [];
  const placedStands: PlacedStand[] = [];

  stands.forEach((stand, s) => {
    const centre = -90 + s * span; // the first stand is at the top
    const label = point(outer + 22, centre);
    placedStands.push({ id: stand.id, name: stand.name, labelX: label.x, labelY: label.y });

    tiersOf(stand).forEach((tier, ring) => {
      const inRing = stand.blocks.filter((b) => b.tier === tier);
      const width = (span - STAND_GAP) / inRing.length;
      const r0 = INNER + ring * (RING_DEPTH + RING_GAP);
      const r1 = r0 + RING_DEPTH;
      inRing.forEach((block, i) => {
        const from = centre - (span - STAND_GAP) / 2 + i * width;
        const gap = Math.min(BLOCK_GAP, width / 4);
        const mid = point((r0 + r1) / 2, from + width / 2);
        blocks.push({ block, stand, path: wedge(r0, r1, from + gap / 2, from + width - gap / 2), labelX: mid.x, labelY: mid.y });
      });
    });
  });
  return { blocks, stands: placedStands, halfWidth: outer + 60, halfHeight: round(outer * SQUASH + 40) };
}

export const SEAT_GAP = 26;

/** Rows from the pitch outwards, each centred. x is relative to the middle of the block. */
export function placeSeats(block: LayoutBlock) {
  const longest = Math.max(1, ...block.rows.map((r) => r.seats.length));
  return {
    width: (longest + 3) * SEAT_GAP, // room for the row labels on both sides
    height: (block.rows.length + 1) * SEAT_GAP,
    rows: block.rows.map((row, r) => ({
      label: row.label,
      y: (r + 1) * SEAT_GAP,
      seats: row.seats.map((seat, i) => ({ seat, x: (i - (row.seats.length - 1) / 2) * SEAT_GAP })),
    })),
  };
}
