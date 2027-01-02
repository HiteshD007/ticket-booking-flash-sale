"use client";

import { useEffect, useState } from "react";
import { splitDuration } from "@/lib/format";

const UNITS = ["days", "hours", "minutes", "seconds"] as const;

/** The server doesn't know the visitor's clock, so the digits appear only in the browser; until then, a placeholder of the same size. */
export function SaleCountdown({ at }: { at: string }) {
  const [now, setNow] = useState<number | null>(null);
  useEffect(() => {
    setNow(Date.now());
    const t = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(t);
  }, []);
  const left = now === null ? null : new Date(at).getTime() - now;
  if (left !== null && left <= 0) return <p className="font-display text-3xl font-bold">The sale is open now</p>;
  const parts = left === null ? null : splitDuration(left);
  return (
    <div role="timer" className="flex gap-5">
      {UNITS.map((u) => (
        <div key={u}>
          <div className="font-display text-4xl leading-none font-bold tabular-nums sm:text-5xl">{parts ? String(parts[u]).padStart(2, "0") : "––"}</div>
          <div className="mt-1 text-sm text-white/75">{u}</div>
        </div>
      ))}
    </div>
  );
}
