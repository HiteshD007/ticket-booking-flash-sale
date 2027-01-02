"use client";

import type { Layout } from "@/lib/api/types";
import { titleCase } from "@/lib/format";
import { TextField } from "./form";

/** blockId → what was typed. */
export type Prices = Record<string, string>;

/** One price per tier is enough for most matches; each block can still have its own. */
export function PriceFields({ layout, value, onChange }: { layout: Layout; value: Prices; onChange: (p: Prices) => void }) {
  const blocks = layout.stands.flatMap((s) => s.blocks);
  const tiers = [...new Set(blocks.map((b) => b.tier))];
  const field = { type: "number", min: 1, max: 99_999_999, step: "0.01", inputMode: "decimal" } as const;
  return (
    <div className="space-y-4">
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        {tiers.map((tier) => {
          const ids = blocks.filter((b) => b.tier === tier).map((b) => b.id);
          const same = ids.every((id) => value[id] === value[ids[0]!]);
          return (
            <TextField key={tier} label={`${titleCase(tier)} price (₹)`} {...field} required={ids.some((id) => !value[id])} placeholder={same ? undefined : "Differs per block"}
                       hint={`${ids.length} ${ids.length === 1 ? "block" : "blocks"}`} value={same ? (value[ids[0]!] ?? "") : ""}
                       onChange={(e) => onChange({ ...value, ...Object.fromEntries(ids.map((id) => [id, e.target.value])) })} />
          );
        })}
      </div>
      <details>
        <summary className="cursor-pointer font-medium">Set prices per block</summary>
        <div className="mt-3 space-y-4">
          {layout.stands.map((s) => (
            <fieldset key={s.id}>
              <legend className="mb-2 font-display text-lg font-bold">{s.name}</legend>
              <div className="grid grid-cols-2 gap-3 sm:grid-cols-4 lg:grid-cols-6">
                {s.blocks.map((b) => (
                  <TextField key={b.id} label={`Block ${b.code}`} {...field} value={value[b.id] ?? ""} onChange={(e) => onChange({ ...value, [b.id]: e.target.value })} />
                ))}
              </div>
            </fieldset>
          ))}
        </div>
      </details>
    </div>
  );
}

export const toPriceInput = (layout: Layout, prices: Prices) =>
  layout.stands.flatMap((s) => s.blocks).map((b) => ({ blockId: b.id, price: Number(prices[b.id]) }));
