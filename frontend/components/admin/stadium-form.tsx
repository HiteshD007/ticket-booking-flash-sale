"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeft } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useMemo, useState } from "react";
import { type BlockInfo, StadiumOverview } from "@/components/seat-map/stadium-overview";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { adminApi } from "@/lib/api/admin";
import { api } from "@/lib/api/client";
import type { AdminStadium, BlockPrice, Layout, Tier } from "@/lib/api/types";
import { titleCase } from "@/lib/format";
import { type BlockDraft, buildStands, countSeats, fromLayout, MAX_SEATS, newBlock, type StandDraft, TIERS, toLayoutRequest, toPreview } from "@/lib/stadium-draft";
import { Choice, ConfirmButton, FormError, Section, SelectField, TextField } from "./form";
import { useAdminSave, useStadiums } from "./use-admin";

export function StadiumEditor({ id }: { id: string }) {
  const { data, error } = useStadiums();
  const stadium = data?.find((s) => s.id === id);
  const layout = useQuery({ queryKey: ["layout", id, stadium?.layoutVersion], queryFn: () => api.layout(id, stadium!.layoutVersion), enabled: !!stadium });
  if (data && !stadium) return <p className="text-lg">There is no such stadium. <Link href="/admin/stadiums" className="underline">See all stadiums</Link>.</p>;
  if (error ?? layout.error) return <FormError error={error ?? layout.error} />;
  if (!stadium || !layout.data) return <Skeleton className="h-96" />;
  return <StadiumForm key={stadium.layoutVersion} stadium={stadium} layout={layout.data} />;
}

export function StadiumForm({ stadium, layout }: { stadium?: AdminStadium; layout?: Layout }) {
  const router = useRouter();
  const [info, setInfo] = useState({ name: stadium?.name ?? "", state: stadium?.state ?? "", country: stadium?.country ?? "India" });
  const [stands, setStands] = useState<StandDraft[]>(() => (layout?.stands.length ? fromLayout(layout) : buildStands(4, 3, 10, 16)));
  const [layoutChanged, setLayoutChanged] = useState(!layout?.stands.length);
  const frozen = !!stadium?.hasMatches;
  const seats = countSeats(stands);
  const change = (next: StandDraft[]) => { setStands(next); setLayoutChanged(true); };

  const save = useAdminSave(async () => {
    const input = { name: info.name.trim(), country: info.country.trim(), state: info.state.trim() || null };
    if (stadium) await adminApi.updateStadium(stadium.id, input);
    const id = stadium?.id ?? (await adminApi.createStadium(input)).id;
    if (!layoutChanged || frozen) return;
    try {
      await adminApi.saveLayout(id, toLayoutRequest(stands));
    } catch (e) {
      // Two requests, and only the second failed. Trying again would create the stadium twice, so take it back.
      if (!stadium) await adminApi.deleteStadium(id);
      throw e;
    }
  }, "Stadium saved", () => router.push("/admin/stadiums"));
  const remove = useAdminSave(() => adminApi.deleteStadium(stadium!.id), "Stadium deleted", () => router.push("/admin/stadiums"));
  const set = (field: keyof typeof info) => (e: React.ChangeEvent<HTMLInputElement>) => setInfo({ ...info, [field]: e.target.value });

  return (
    <div className="space-y-5">
      <form className="space-y-5" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined); }}>
        <div>
          <Link href="/admin/stadiums" className="inline-flex items-center gap-1 text-sm text-muted-foreground hover:text-foreground"><ArrowLeft aria-hidden="true" className="size-4" />Stadiums</Link>
          <h1 className="mt-2 font-display text-4xl font-bold">{stadium?.name ?? "New stadium"}</h1>
        </div>
        <Section title="Name and place">
          <div className="grid gap-4 sm:grid-cols-3">
            <TextField label="Stadium name" required maxLength={150} value={info.name} onChange={set("name")} />
            <TextField label="State" maxLength={100} value={info.state} onChange={set("state")} />
            <TextField label="Country" required maxLength={100} value={info.country} onChange={set("country")} />
          </div>
        </Section>
        {!stadium && <QuickLayout onBuild={change} />}
        <div className="grid items-start gap-5 lg:grid-cols-[minmax(0,1fr)_26rem]">
          <Section title="Stands and blocks">
            {frozen ? <p>This stadium has matches, so its seats can&apos;t change any more: sold tickets point to them.</p> : <StandsEditor stands={stands} onChange={change} />}
          </Section>
          <div className="lg:sticky lg:top-5"><Section title={`${seats.toLocaleString("en-IN")} seats`}><Preview stands={stands} /></Section></div>
        </div>
        {seats > MAX_SEATS && <p className="text-destructive">A stadium can have {MAX_SEATS.toLocaleString("en-IN")} seats at most.</p>}
        <FormError error={save.error} />
        <Button type="submit" size="lg" disabled={save.isPending || seats > MAX_SEATS}>{save.isPending ? "Saving…" : "Save stadium"}</Button>
      </form>
      {stadium && !frozen && (
        <Section title="Delete this stadium">
          <div className="flex flex-wrap items-center justify-between gap-4">
            <p>It has no matches, so it can be removed.</p>
            <ConfirmButton trigger="Delete stadium" title={`Delete ${stadium.name}?`} text="The stadium and its seats are removed. This can't be undone." confirm="Delete stadium"
                           pending={remove.isPending} error={remove.error} onConfirm={() => remove.mutate(undefined)} />
          </div>
        </Section>
      )}
    </div>
  );
}

const SIZES = [["stands", "Stands", 12], ["blocks", "Blocks per stand", 20], ["rows", "Rows per block", 100], ["seats", "Seats per row", 200]] as const;

/** A whole stadium from four numbers. The details can be changed below. */
function QuickLayout({ onBuild }: { onBuild: (s: StandDraft[]) => void }) {
  const [n, setN] = useState({ stands: "4", blocks: "3", rows: "10", seats: "16" });
  const ok = SIZES.every(([key, , max]) => Number.isInteger(Number(n[key])) && Number(n[key]) >= 1 && Number(n[key]) <= max);
  return (
    <Section title="Size">
      <div className="grid grid-cols-2 items-end gap-4 sm:grid-cols-5">
        {SIZES.map(([key, label, max]) => <TextField key={key} label={label} type="number" min={1} max={max} value={n[key]} onChange={(e) => setN({ ...n, [key]: e.target.value })} />)}
        <Button type="button" variant="outline" disabled={!ok} onClick={() => onBuild(buildStands(Number(n.stands), Number(n.blocks), Number(n.rows), Number(n.seats)))}>Build layout</Button>
      </div>
      <p className="mt-3 text-sm text-muted-foreground">This replaces the stands below.</p>
    </Section>
  );
}

function StandsEditor({ stands, onChange }: { stands: StandDraft[]; onChange: (s: StandDraft[]) => void }) {
  const changeStand = (key: string, part: Partial<StandDraft>) => onChange(stands.map((s) => (s.key === key ? { ...s, ...part } : s)));
  const changeBlock = (stand: StandDraft, key: string, part: Partial<BlockDraft>) => changeStand(stand.key, { blocks: stand.blocks.map((b) => (b.key === key ? { ...b, ...part } : b)) });
  const last = (stand: StandDraft) => stand.blocks.at(-1);
  return (
    <div className="space-y-6">
      {stands.map((s) => (
        <fieldset key={s.key} className="rounded-lg border p-4">
          <legend className="px-1 font-display text-xl font-bold">{s.name || "Stand"}</legend>
          <div className="flex flex-wrap items-end gap-3">
            <TextField className="min-w-40 flex-1" label="Stand name" required maxLength={100} value={s.name} onChange={(e) => changeStand(s.key, { name: e.target.value })} />
            <TextField className="w-24" label="Gate" maxLength={20} value={s.gate} onChange={(e) => changeStand(s.key, { gate: e.target.value })} />
            {stands.length > 1 && <Button type="button" variant="ghost" onClick={() => onChange(stands.filter((x) => x !== s))}>Remove stand</Button>}
          </div>
          <ul className="mt-4 space-y-4">
            {s.blocks.map((b) => (
              <li key={b.key} className="grid grid-cols-3 items-end gap-3 border-t pt-4 sm:grid-cols-[5rem_1fr_5rem_5rem_auto_auto]">
                <TextField id={`code-${b.key}`} label="Block" required maxLength={20} value={b.code} onChange={(e) => changeBlock(s, b.key, { code: e.target.value })} />
                <SelectField className="col-span-2 sm:col-span-1" label="Tier" value={b.tier} onChange={(e) => changeBlock(s, b.key, { tier: e.target.value as Tier })}>
                  {TIERS.map((t) => <option key={t} value={t}>{titleCase(t)}</option>)}
                </SelectField>
                <TextField label="Rows" type="number" min={1} max={100} required value={b.rows || ""} onChange={(e) => changeBlock(s, b.key, { rows: Number(e.target.value) })} />
                <TextField label="Seats/row" type="number" min={1} max={200} required value={b.seats || ""} onChange={(e) => changeBlock(s, b.key, { seats: Number(e.target.value) })} />
                <Choice type="checkbox" className="h-10" checked={b.covered} onChange={(e) => changeBlock(s, b.key, { covered: e.target.checked })}>Roof</Choice>
                {s.blocks.length > 1 && <Button type="button" variant="ghost" size="sm" className="mb-1" aria-label={`Remove block ${b.code}`} onClick={() => changeStand(s.key, { blocks: s.blocks.filter((x) => x !== b) })}>Remove</Button>}
              </li>
            ))}
          </ul>
          <Button type="button" variant="outline" size="sm" className="mt-4" onClick={() => changeStand(s.key, { blocks: [...s.blocks, newBlock(s.name, s.blocks.length, last(s)?.rows ?? 10, last(s)?.seats ?? 16)] })}>Add block</Button>
        </fieldset>
      ))}
      <Button type="button" variant="outline" onClick={() => {
        const name = `Stand ${stands.length + 1}`;
        onChange([...stands, { ...buildStands(1, 3, 10, 16)[0]!, name, gate: `G${stands.length + 1}`, blocks: [0, 1, 2].map((i) => newBlock(name, i, 10, 16)) }]);
      }}>Add stand</Button>
    </div>
  );
}

const NO_PRICES: Map<string, BlockPrice> = new Map();

/** The customers' own map, so what you see is what they get. Clicking a block goes to its fields. */
function Preview({ stands }: { stands: StandDraft[] }) {
  const { layout, info } = useMemo(() => {
    const p = toPreview(stands);
    return { layout: p.layout, info: new Map<string, BlockInfo>([...p.seats].map(([id, total]) => [id, { available: total, total, selected: 0 }])) };
  }, [stands]);
  return <StadiumOverview layout={layout} info={info} prices={NO_PRICES} onOpen={(key) => document.getElementById(`code-${key}`)?.focus()} />;
}
