"use client";

import { memo, useMemo } from "react";
import type { BlockPrice, Layout } from "@/lib/api/types";
import { formatMoney } from "@/lib/format";
import { placeBlocks } from "@/lib/seats/geometry";

export interface BlockInfo { available: number; total: number; selected: number }

/** Text colours differ because white is unreadable on the light fills. */
function look({ available, total, selected }: BlockInfo) {
  if (selected > 0) return { shape: "fill-seat-selected stroke-white stroke-3", text: "fill-white" };
  const share = total === 0 ? 0 : available / total;
  if (share === 0) return { shape: "fill-seat-booked", text: "fill-brand" };
  if (share < 0.2) return { shape: "fill-seat-held", text: "fill-brand" };
  return share < 0.6 ? { shape: "fill-seat-filling", text: "fill-brand" } : { shape: "fill-seat-available", text: "fill-white" };
}

const STRIPES = [-120, -80, -40, 0, 40, 80, 120];

/** Level 1 (D-023): one shape per block, so even a 100K-seat stadium is only a few hundred elements. */
export const StadiumOverview = memo(function StadiumOverview({ layout, info, prices, onOpen }: {
  layout: Layout; info: Map<string, BlockInfo>; prices: Map<string, BlockPrice>; onOpen: (blockId: string) => void;
}) {
  const map = useMemo(() => placeBlocks(layout.stands), [layout]);
  const { halfWidth: w, halfHeight: h } = map;
  const roomy = map.blocks.length <= 24; // only then does a price fit inside a block
  const codeSize = roomy ? "text-[26px] sm:text-[20px]" : map.blocks.length > 60 ? "text-[8px]" : "text-[13px]";

  return (
    <svg viewBox={`${-w} ${-h} ${2 * w} ${2 * h}`} className="w-full" role="group" aria-label="Stadium map: choose a block">
      <defs><clipPath id="overview-outfield"><ellipse rx={158} ry={129} /></clipPath></defs>
      {/* The stadium itself; it shows through the gaps between blocks as aisles. */}
      <ellipse rx={w - 53} ry={h - 34} className="fill-brand" />
      <g clipPath="url(#overview-outfield)">
        <rect x={-160} y={-130} width={320} height={260} className="fill-outfield" />
        {STRIPES.map((x) => <rect key={x} x={x - 10} y={-130} width={20} height={260} className="fill-outfield-stripe" />)}
      </g>
      <ellipse rx={148} ry={120} className="fill-none stroke-white stroke-2" />
      <ellipse rx={72} ry={62} className="fill-none stroke-white/60" strokeDasharray="5 5" />
      <rect x={-8} y={-32} width={16} height={64} rx={1} className="fill-pitch-strip" />
      <path d="M-8 -25H8M-8 25H8" className="stroke-white stroke-[1.5]" />
      {map.stands.map((s) => (
        // Names at the sides run along the stand, so even long ones stay inside the picture.
        <text key={s.id} transform={Math.abs(s.labelX) > Math.abs(s.labelY) ? `translate(${s.labelX + Math.sign(s.labelX) * 4} ${s.labelY}) rotate(${Math.sign(s.labelX) * 90})` : `translate(${s.labelX} ${s.labelY + Math.sign(s.labelY) * 8})`} textAnchor="middle" dominantBaseline="middle" className="fill-foreground font-display text-[24px] font-semibold sm:text-[18px]">{s.name}</text>
      ))}
      {map.blocks.map(({ block, stand, path, labelX, labelY }) => {
        const i = info.get(block.id) ?? { available: 0, total: 0, selected: 0 };
        const price = prices.get(block.id);
        const { shape, text } = look(i);
        const open = () => onOpen(block.id);
        return (
          <g key={block.id} role="button" tabIndex={0} onClick={open}
             onKeyDown={(e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); open(); } }}
             aria-label={`${stand.name}, block ${block.code}: ${i.available} of ${i.total} seats available${i.selected ? `, ${i.selected} selected` : ""}${price ? `, from ${formatMoney(price.blockFinalPrice)}` : ""}`}
             className="group cursor-pointer outline-none">
            <path d={path} className={`${shape} transition-opacity group-hover:opacity-85 group-focus-visible:stroke-white group-focus-visible:stroke-5`} />
            <g textAnchor="middle" dominantBaseline="middle" className={`pointer-events-none ${text}`}>
              <text x={labelX} y={labelY} dy={roomy ? -14 : 0} className={`font-display font-bold ${codeSize} ${roomy ? "max-sm:translate-y-[14px]" : ""}`}>{block.code}</text>
              {roomy && (
                <g className="max-sm:hidden">
                  {price && <text x={labelX} y={labelY + 5} className="text-[14px] font-semibold">{formatMoney(price.blockFinalPrice)}</text>}
                  <text x={labelX} y={labelY + 21} className="text-[12px]">{i.selected ? `${i.selected} selected` : i.available === 0 ? "Sold out" : `${i.available} left`}</text>
                </g>
              )}
            </g>
          </g>
        );
      })}
    </svg>
  );
});
