"use client";

import { useState } from "react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { adminApi } from "@/lib/api/admin";
import type { Layout, MatchDetail, Sale } from "@/lib/api/types";
import { formatDateTime, fromIstInput, toIstInput } from "@/lib/format";
import { Choice, ConfirmButton, FormError, Section, TextField } from "./form";
import { useAdminSave } from "./use-admin";

export function SalesSection({ match, layout }: { match: MatchDetail; layout: Layout }) {
  const [editing, setEditing] = useState<string | null>(null); // a sale's id, or "new"
  const close = () => setEditing(null);
  const codes = new Map(layout.stands.flatMap((s) => s.blocks.map((b) => [b.id, b.code] as const)));
  const sales = [...match.sales].sort((a, b) => b.startsAt.localeCompare(a.startsAt));
  return (
    <Section title="Flash sales" action={editing !== "new" && <Button onClick={() => setEditing("new")}>New flash sale</Button>}>
      {editing === "new" && <div className="mb-5"><SaleForm match={match} layout={layout} onDone={close} /></div>}
      {sales.length === 0 && editing !== "new" && <p className="text-muted-foreground">No sales yet. Everyone pays the normal price.</p>}
      <ul className="divide-y">
        {sales.map((s) => (
          <li key={s.id} className="py-4 first:pt-0 last:pb-0">
            {editing === s.id ? <SaleForm match={match} layout={layout} sale={s} onDone={close} /> : <SaleRow matchId={match.id} sale={s} codes={codes} onEdit={() => setEditing(s.id)} />}
          </li>
        ))}
      </ul>
    </Section>
  );
}

function SaleRow({ matchId, sale: s, codes, onEdit }: { matchId: string; sale: Sale; codes: Map<string, string>; onEdit: () => void }) {
  const remove = useAdminSave(() => adminApi.deleteSale(matchId, s.id), s.openNow ? "Sale ended" : "Sale deleted");
  const ended = new Date(s.endsAt).getTime() <= Date.now();
  const covers = s.scope === "ALL" ? "whole stadium" : s.scope === "BLOCKS" ? `blocks ${s.blockIds.map((id) => codes.get(id)).sort().join(", ")}` : `${s.seatIndexes.length} seats`;
  return (
    <div className="flex flex-wrap items-center justify-between gap-3">
      <div className={ended ? "opacity-60" : ""}>
        <h3 className="flex flex-wrap items-center gap-2 font-display text-xl font-bold">
          {s.discountPercent}% off: {s.name}
          {s.openNow ? <Badge className="h-6 bg-sale font-sans text-white">Open now</Badge> : <Badge variant="secondary" className="h-6 font-sans">{ended ? "Ended" : "Planned"}</Badge>}
        </h3>
        <p className="text-sm text-muted-foreground">{formatDateTime(s.startsAt)} to {formatDateTime(s.endsAt)}, {covers}</p>
      </div>
      <div className="flex gap-2">
        {!ended && <Button size="sm" variant="outline" aria-label={`Edit ${s.name}`} onClick={onEdit}>Edit</Button>}
        <ConfirmButton size="sm" trigger={s.openNow ? "End now" : "Delete"} title={s.openNow ? `End ${s.name} now?` : `Delete ${s.name}?`}
                       text="New checkouts pay the normal price. People who already booked keep their discount." confirm={s.openNow ? "End sale" : "Delete sale"}
                       pending={remove.isPending} error={remove.error} onConfirm={() => remove.mutate(undefined)} />
      </div>
    </div>
  );
}

function SaleForm({ match, layout, sale, onDone }: { match: MatchDetail; layout: Layout; sale?: Sale; onDone: () => void }) {
  const [name, setName] = useState(sale?.name ?? "Flash sale");
  const [discount, setDiscount] = useState(String(sale?.discountPercent ?? 20));
  const [startNow, setStartNow] = useState(!sale);
  const [startsAt, setStartsAt] = useState(sale ? toIstInput(sale.startsAt) : "");
  const [minutes, setMinutes] = useState(sale ? String(Math.round((new Date(sale.endsAt).getTime() - new Date(sale.startsAt).getTime()) / 60_000)) : "60");
  const [scope, setScope] = useState<Sale["scope"]>(sale?.scope ?? "ALL");
  const [blocks, setBlocks] = useState<ReadonlySet<string>>(new Set(sale?.blockIds));

  const save = useAdminSave(() => {
    // The input has no seconds: an untouched start keeps its own.
    const start = startNow ? new Date().toISOString() : sale && startsAt === toIstInput(sale.startsAt) ? sale.startsAt : fromIstInput(startsAt);
    const input = {
      name: name.trim(), discountPercent: Number(discount), startsAt: start, durationMinutes: Number(minutes), scope,
      blockIds: scope === "BLOCKS" ? [...blocks] : [], seatIndexes: scope === "SEATS" ? sale!.seatIndexes : [],
    };
    return sale ? adminApi.updateSale(match.id, sale.id, input) : adminApi.createSale(match.id, input);
  }, sale ? "Sale saved" : startNow ? "The sale is open" : "Sale planned", onDone);

  const toggle = (ids: string[], on: boolean) => {
    const next = new Set(blocks);
    for (const id of ids) on ? next.add(id) : next.delete(id);
    setBlocks(next);
  };
  return (
    <form aria-label={sale ? `Edit ${sale.name}` : "New flash sale"} className="space-y-5 rounded-xl bg-muted p-4 sm:p-5" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined); }}>
      <div className="grid gap-4 sm:grid-cols-3">
        <TextField label="Sale name" required maxLength={100} value={name} onChange={(e) => setName(e.target.value)} />
        <TextField label="Discount (%)" type="number" min={1} max={99} required value={discount} onChange={(e) => setDiscount(e.target.value)} />
        <TextField label="Lasts (minutes)" type="number" min={1} max={43_200} required value={minutes} onChange={(e) => setMinutes(e.target.value)} />
      </div>
      <fieldset>
        <legend className="mb-1 text-sm font-medium">Starts</legend>
        <div className="flex flex-wrap items-center gap-x-6 gap-y-2">
          <Choice type="radio" name="start" checked={startNow} onChange={() => setStartNow(true)}>Now</Choice>
          <Choice type="radio" name="start" checked={!startNow} onChange={() => setStartNow(false)}>At a set time</Choice>
          {!startNow && <TextField label="Start time (India time)" type="datetime-local" required value={startsAt} onChange={(e) => setStartsAt(e.target.value)} />}
        </div>
      </fieldset>
      <fieldset>
        <legend className="mb-1 text-sm font-medium">Seats on sale</legend>
        <div className="flex flex-wrap gap-x-6">
          <Choice type="radio" name="scope" checked={scope === "ALL"} onChange={() => setScope("ALL")}>Whole stadium</Choice>
          <Choice type="radio" name="scope" checked={scope === "BLOCKS"} onChange={() => setScope("BLOCKS")}>Chosen blocks</Choice>
          {sale?.scope === "SEATS" && <Choice type="radio" name="scope" checked={scope === "SEATS"} onChange={() => setScope("SEATS")}>The same {sale.seatIndexes.length} seats</Choice>}
        </div>
        {scope === "BLOCKS" && (
          <div className="mt-3 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            {layout.stands.map((s) => {
              const ids = s.blocks.map((b) => b.id);
              return (
                <div key={s.id} className="rounded-lg border bg-card p-3">
                  <Choice type="checkbox" className="font-display text-lg font-bold" checked={ids.every((id) => blocks.has(id))} onChange={(e) => toggle(ids, e.target.checked)}>{s.name}</Choice>
                  <div className="ml-6 flex flex-wrap gap-x-4">
                    {s.blocks.map((b) => <Choice key={b.id} type="checkbox" checked={blocks.has(b.id)} onChange={(e) => toggle([b.id], e.target.checked)}>{b.code}</Choice>)}
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </fieldset>
      <FormError error={save.error} />
      <div className="flex gap-3">
        <Button type="submit" disabled={save.isPending || (scope === "BLOCKS" && blocks.size === 0)}>{sale ? "Save sale" : startNow ? "Start sale" : "Plan sale"}</Button>
        <Button type="button" variant="ghost" onClick={onDone}>Close</Button>
      </div>
    </form>
  );
}
