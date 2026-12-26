"use client";

import { memo, useMemo } from "react";
import type { Layout } from "@/lib/api/types";
import { placeBlocks } from "@/lib/seats/geometry";

export interface BlockInfo { available: number; total: number; selected: number }

function fill({ available, total }: BlockInfo) {
  const share = total === 0 ? 0 : available / total;
  if (share === 0) return "fill-seat-booked";
  if (share < 0.2) return "fill-seat-held";
  return share < 0.6 ? "fill-seat-available/60" : "fill-seat-available";
}

/** Level 1 (D-023): one shape per block, so even a 100K-seat stadium is only a few hundred elements. */
export const StadiumOverview = memo(function StadiumOverview({ layout, info, onOpen }: {
  layout: Layout; info: Map<string, BlockInfo>; onOpen: (blockId: string) => void;
}) {
  const map = useMemo(() => placeBlocks(layout.stands), [layout]);
  const { halfWidth: w, halfHeight: h } = map;
  const small = map.blocks.length > 60;

  return (
    <svg viewBox={`${-w} ${-h} ${2 * w} ${2 * h}`} className="w-full" role="group" aria-label="Stadium map: choose a block">
      <ellipse rx={130} ry={105} className="fill-pitch" />
      <rect x={-7} y={-32} width={14} height={64} rx={2} className="fill-pitch-strip" />
      {map.stands.map((s) => (
        <text key={s.id} x={s.labelX} y={s.labelY} textAnchor="middle" dominantBaseline="middle" className="fill-muted-foreground text-[13px]">{s.name}</text>
      ))}
      {map.blocks.map(({ block, stand, path, labelX, labelY }) => {
        const i = info.get(block.id) ?? { available: 0, total: 0, selected: 0 };
        const open = () => onOpen(block.id);
        return (
          <g key={block.id} role="button" tabIndex={0} onClick={open}
             onKeyDown={(e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); open(); } }}
             aria-label={`${stand.name}, block ${block.code}: ${i.available} of ${i.total} seats available${i.selected ? `, ${i.selected} selected` : ""}`}
             className="group cursor-pointer outline-none">
            <path d={path} className={`${fill(i)} ${i.selected ? "stroke-seat-selected stroke-4" : "stroke-background stroke-1"} transition-opacity group-hover:opacity-75 group-focus-visible:stroke-ring group-focus-visible:stroke-4`} />
            <text x={labelX} y={labelY} textAnchor="middle" dominantBaseline="middle"
                  className={`pointer-events-none fill-white font-medium ${small ? "text-[8px]" : "text-[13px]"}`}>{block.code}</text>
          </g>
        );
      })}
    </svg>
  );
});
