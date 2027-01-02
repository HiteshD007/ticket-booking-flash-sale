"use client";

import { useQuery } from "@tanstack/react-query";
import { cn } from "cn";
import { ArrowLeft } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { Button, buttonVariants } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { adminApi } from "@/lib/api/admin";
import { api } from "@/lib/api/client";
import type { AdminMatch, Layout, MatchDetail } from "@/lib/api/types";
import { formatDateTime, formatMoney, fromIstInput, toIstInput } from "@/lib/format";
import { ConfirmButton, FormError, Section, TextField } from "./form";
import { PriceFields, type Prices, toPriceInput } from "./price-fields";
import { SalesSection } from "./sales-section";
import { useAdminSave } from "./use-admin";
import { WaitingRoomSection } from "./waiting-room-section";

export function MatchEditor({ id }: { id: string }) {
  const { data, error } = useQuery({ queryKey: ["admin", "match", id], queryFn: () => adminApi.match(id) });
  const stadium = data?.match.stadium;
  const layout = useQuery({
    queryKey: ["layout", stadium?.id, stadium?.layoutVersion], queryFn: () => api.layout(stadium!.id, stadium!.layoutVersion), enabled: !!stadium,
  });
  if (!data) return error ? <FormError error={error} /> : <Skeleton className="h-96" />;

  const { match } = data;
  const cancelled = match.status === "CANCELLED";
  const started = new Date(match.startsAt).getTime() <= Date.now();
  const open = !cancelled && !started;
  return (
    <div className="space-y-5">
      <div>
        <Link href="/admin" className="inline-flex items-center gap-1 text-sm text-muted-foreground hover:text-foreground"><ArrowLeft aria-hidden="true" className="size-4" />Matches</Link>
        <div className="mt-2 flex flex-wrap items-end justify-between gap-4">
          <div>
            <h1 className="font-display text-4xl leading-none font-bold sm:text-5xl">{match.homeTeam} vs {match.awayTeam}</h1>
            <p className="mt-2 text-muted-foreground">{formatDateTime(match.startsAt)} · {match.stadium.name}</p>
          </div>
          <Link href={`/match/${id}`} className={cn(buttonVariants({ variant: "outline" }))}>See it as a customer</Link>
        </div>
      </div>
      {cancelled && <p className="rounded-xl bg-destructive/10 p-4 text-destructive">This match is cancelled. Paid bookings are being refunded in full; that can take a few minutes.</p>}
      {!cancelled && started && <p className="rounded-xl bg-muted p-4">This match has started, so it can&apos;t be changed any more.</p>}
      <Stats id={id} />
      {open && (layout.data ? <SalesSection match={match} layout={layout.data} /> : layout.error ? <FormError error={layout.error} /> : <Skeleton className="h-40" />)}
      {open && <Details data={data} />}
      {open && layout.data && <PricesSection data={data} layout={layout.data} />}
      {open && <WaitingRoomSection matchId={id} />}
      {open && <RefundPolicy match={match} />}
      {(open || data.deletable) && <EndMatch data={data} open={open} />}
    </div>
  );
}

function Stats({ id }: { id: string }) {
  const { data, error } = useQuery({ queryKey: ["admin", "stats", id], queryFn: () => adminApi.stats(id), refetchInterval: 10_000 });
  if (!data) return error ? <FormError error={error} /> : <Skeleton className="h-28" />;
  return (
    <Section title="Sales so far">
      <dl className="flex flex-wrap gap-x-12 gap-y-4">
        {([["Seats sold", data.sold.toLocaleString("en-IN")], ["Revenue", formatMoney(data.revenue)], ["Seats in the ground", data.seats.toLocaleString("en-IN")]] as const).map(([name, value]) => (
          <div key={name}><dt className="text-sm text-muted-foreground">{name}</dt><dd className="font-display text-4xl leading-tight font-bold tabular-nums">{value}</dd></div>
        ))}
      </dl>
      <details className="mt-4">
        <summary className="cursor-pointer font-medium">Per block</summary>
        <div className="mt-2 overflow-x-auto">
          <table className="w-full max-w-2xl text-left tabular-nums">
            <thead className="text-sm text-muted-foreground"><tr><th className="py-1 font-medium">Block</th><th className="text-right font-medium">Sold</th><th className="text-right font-medium">Seats</th><th className="text-right font-medium">Revenue</th></tr></thead>
            <tbody>{data.blocks.map((b) => (
              <tr key={`${b.standName}/${b.blockCode}`} className="border-t"><td className="py-1.5">{b.standName}, {b.blockCode}</td><td className="text-right">{b.sold}</td><td className="text-right">{b.seats}</td><td className="text-right">{formatMoney(b.revenue)}</td></tr>
            ))}</tbody>
          </table>
        </div>
      </details>
    </Section>
  );
}

function Details({ data: { match, editable } }: { data: AdminMatch }) {
  const [form, setForm] = useState({ homeTeam: match.homeTeam, awayTeam: match.awayTeam, startsAt: toIstInput(match.startsAt) });
  const save = useAdminSave(() => adminApi.updateMatch(match.id, { ...form, startsAt: fromIstInput(form.startsAt) }), "Match saved");
  const set = (field: keyof typeof form) => (e: React.ChangeEvent<HTMLInputElement>) => setForm({ ...form, [field]: e.target.value });
  return (
    <Section title="Teams and time">
      <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined); }}>
        {!editable && <p>People have booked this match, so its teams and time are fixed.</p>}
        <div className="grid gap-4 sm:grid-cols-3">
          <TextField label="Home team" required maxLength={100} disabled={!editable} value={form.homeTeam} onChange={set("homeTeam")} />
          <TextField label="Away team" required maxLength={100} disabled={!editable} value={form.awayTeam} onChange={set("awayTeam")} />
          <TextField label="Starts at (India time)" type="datetime-local" required disabled={!editable} value={form.startsAt} onChange={set("startsAt")} />
        </div>
        <FormError error={save.error} />
        {editable && <Button type="submit" disabled={save.isPending}>Save match</Button>}
      </form>
    </Section>
  );
}

function PricesSection({ data, layout }: { data: AdminMatch; layout: Layout }) {
  const [prices, setPrices] = useState<Prices>(() => Object.fromEntries(data.prices.blocks.map((b) => [b.blockId, String(b.basePrice)])));
  const save = useAdminSave(() => adminApi.savePrices(data.match.id, toPriceInput(layout, prices)), "Prices saved");
  return (
    <Section title="Prices">
      <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined); }}>
        <PriceFields layout={layout} value={prices} onChange={setPrices} />
        <p className="text-sm text-muted-foreground">Before any sale discount. Existing bookings keep the price they were made at.</p>
        <FormError error={save.error} />
        <Button type="submit" disabled={save.isPending}>Save prices</Button>
      </form>
    </Section>
  );
}

function RefundPolicy({ match }: { match: MatchDetail }) {
  const [tiers, setTiers] = useState(() => (match.refundPolicy.length ? match.refundPolicy : [{ minHoursBeforeStart: 168, refundPercent: 90 }, { minHoursBeforeStart: 0, refundPercent: 0 }])
    .map((t) => ({ key: t.minHoursBeforeStart, hours: String(t.minHoursBeforeStart), percent: String(t.refundPercent) })));
  const save = useAdminSave(() => adminApi.saveRefundPolicy(match.id, tiers.map((t) => ({ minHoursBeforeStart: Number(t.hours), refundPercent: Number(t.percent) }))), "Refund policy saved");
  const change = (key: number, part: Partial<(typeof tiers)[number]>) => setTiers(tiers.map((t) => (t.key === key ? { ...t, ...part } : t)));
  return (
    <Section title="Refund policy">
      <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined); }}>
        <p>
          {match.refundPolicy.length === 0 && "Not saved yet; this is a suggestion. "}
          The share a customer gets back for giving up a ticket. One rule must be for 0 hours. Customers can&apos;t cancel on the site yet, so this is only stored. If you cancel the match, everyone gets 100%.
        </p>
        <ul className="space-y-3">
          {tiers.map((t) => (
            <li key={t.key} className="flex flex-wrap items-end gap-3">
              <TextField className="w-40" label="Hours before start" type="number" min={0} required value={t.hours} onChange={(e) => change(t.key, { hours: e.target.value })} />
              <TextField className="w-32" label="Refund (%)" type="number" min={0} max={100} required value={t.percent} onChange={(e) => change(t.key, { percent: e.target.value })} />
              {tiers.length > 1 && <Button type="button" variant="ghost" onClick={() => setTiers(tiers.filter((x) => x !== t))}>Remove</Button>}
            </li>
          ))}
        </ul>
        <FormError error={save.error} />
        <div className="flex gap-3">
          <Button type="submit" disabled={save.isPending}>Save policy</Button>
          <Button type="button" variant="outline" disabled={tiers.length >= 20} onClick={() => setTiers([{ key: Date.now(), hours: "", percent: "" }, ...tiers])}>Add a rule</Button>
        </div>
      </form>
    </Section>
  );
}

function EndMatch({ data: { match, deletable }, open }: { data: AdminMatch; open: boolean }) {
  const router = useRouter();
  const name = `${match.homeTeam} vs ${match.awayTeam}`;
  const remove = useAdminSave(() => adminApi.deleteMatch(match.id), "Match deleted", () => router.push("/admin"));
  const cancel = useAdminSave(() => adminApi.cancelMatch(match.id), "Match cancelled");
  return (
    <Section title={deletable ? "Delete this match" : "Cancel this match"}>
      <div className="flex flex-wrap items-center justify-between gap-4">
        {deletable ? (
          <>
            <p>Nobody has booked it, so it can be removed completely.</p>
            <ConfirmButton trigger="Delete match" title={`Delete ${name}?`} text="The match, its prices and its sales are removed. This can't be undone."
                           confirm="Delete match" pending={remove.isPending} error={remove.error} onConfirm={() => remove.mutate(undefined)} />
          </>
        ) : open && (
          <>
            <p>It has bookings, so it can&apos;t be deleted. Cancelling ends them and refunds every payment in full.</p>
            <ConfirmButton trigger="Cancel match" title={`Cancel ${name}?`} text="Every booking ends and everyone who paid gets all of their money back. This can't be undone."
                           confirm="Cancel match and refund" pending={cancel.isPending} error={cancel.error} onConfirm={() => cancel.mutate(undefined)} />
          </>
        )}
      </div>
    </Section>
  );
}
