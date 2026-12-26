"use client";

import { memo, useMemo } from "react";
import type { LayoutBlock, LayoutSeat } from "@/lib/api/types";
import { placeSeats } from "@/lib/seats/geometry";
import { SeatStatus, statusAt } from "@/lib/seats/status";

const STATUS_TEXT = ["available", "held by someone", "booked", "not for sale"] as const;
const STATUS_FILL = ["fill-seat-available", "fill-seat-held", "fill-seat-booked", "fill-seat-blocked"] as const;

export interface SeatRef { seat: LayoutSeat; rowLabel: string; block: LayoutBlock }
type Hover = (target: { ref: SeatRef; x: number; y: number } | null) => void;

interface SeatProps {
  seat: LayoutSeat; rowLabel: string; block: LayoutBlock; x: number; y: number;
  status: SeatStatus; selected: boolean; onToggle: (index: number) => void; onHover: Hover;
}

/** memo: a poll every 2 s creates a new status array, but only seats whose own status changed render again. */
const Seat = memo(function Seat({ seat, rowLabel, block, x, y, status, selected, onToggle, onHover }: SeatProps) {
  const usable = selected || status === SeatStatus.AVAILABLE;
  const show = (el: Element) => {
    const r = el.getBoundingClientRect();
    onHover({ ref: { seat, rowLabel, block }, x: r.left + r.width / 2, y: r.top });
  };
  return (
    <circle cx={x} cy={y} r={9.5}
      role="checkbox" aria-checked={selected} aria-disabled={!usable} tabIndex={usable ? 0 : -1}
      aria-label={`Row ${rowLabel} seat ${seat.number}, ${selected ? "selected" : STATUS_TEXT[status]}`}
      data-seat={seat.index} data-status={selected ? "selected" : STATUS_TEXT[status]}
      className={`${selected ? "fill-seat-selected" : STATUS_FILL[status]} ${usable ? "cursor-pointer hover:opacity-75" : "cursor-not-allowed"} ${seat.type === "STANDARD" ? "" : "stroke-foreground stroke-2"} outline-none focus-visible:stroke-ring focus-visible:stroke-4`}
      onClick={() => usable && onToggle(seat.index)}
      onKeyDown={(e) => { if (usable && (e.key === "Enter" || e.key === " ")) { e.preventDefault(); onToggle(seat.index); } }}
      onMouseEnter={(e) => show(e.currentTarget)} onMouseLeave={() => onHover(null)}
      onFocus={(e) => show(e.currentTarget)} onBlur={() => onHover(null)} />
  );
});

/** Level 2 (D-023): the seats of one block. */
export function BlockView({ block, status, selected, onToggle, onHover }: {
  block: LayoutBlock; status: Uint8Array; selected: ReadonlySet<number>; onToggle: (index: number) => void; onHover: Hover;
}) {
  const { width, height, rows } = useMemo(() => placeSeats(block), [block]);
  const labelX = width / 2 - 14;
  return (
    <div className="overflow-x-auto">
      <p className="mb-2 rounded-md bg-pitch py-1 text-center text-xs text-white">Pitch</p>
      {/* Never shrinks below a tappable size; wide blocks scroll sideways instead. */}
      <svg viewBox={`${-width / 2} 0 ${width} ${height}`} style={{ minWidth: width * 0.8, maxWidth: width * 1.6 }}
           className="mx-auto w-full" role="group" aria-label={`Seats in block ${block.code}`}>
        {rows.map((row) => (
          <g key={row.label}>
            {[-labelX, labelX].map((x) => (
              <text key={x} x={x} y={row.y} textAnchor="middle" dominantBaseline="middle" className="fill-muted-foreground text-[10px]">{row.label}</text>
            ))}
            {row.seats.map(({ seat, x }) => seat.active && (
              <Seat key={seat.index} seat={seat} rowLabel={row.label} block={block} x={x} y={row.y}
                    status={statusAt(status, seat.index)} selected={selected.has(seat.index)} onToggle={onToggle} onHover={onHover} />
            ))}
          </g>
        ))}
      </svg>
    </div>
  );
}
