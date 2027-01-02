"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";
import { DateBlock } from "@/components/date-block";
import { Badge } from "@/components/ui/badge";
import { Button, buttonVariants } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { adminApi } from "@/lib/api/admin";
import type { MatchListItem } from "@/lib/api/types";
import { formatDateTime } from "@/lib/format";
import { FormError } from "./form";

export function MatchAdminList() {
  const [past, setPast] = useState(false);
  const [page, setPage] = useState(0);
  const { data, error } = useQuery({ queryKey: ["admin", "matches", past, page], queryFn: () => adminApi.matches(past, page), placeholderData: keepPreviousData });
  const show = (p: boolean) => { setPast(p); setPage(0); };
  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="font-display text-4xl font-bold">Matches</h1>
        <Link href="/admin/matches/new" className={buttonVariants()}>New match</Link>
      </div>
      <div className="flex gap-2">
        <Button size="sm" variant={past ? "outline" : "default"} aria-pressed={!past} onClick={() => show(false)}>Upcoming</Button>
        <Button size="sm" variant={past ? "default" : "outline"} aria-pressed={past} onClick={() => show(true)}>Past</Button>
      </div>
      <FormError error={error} />
      {!data && !error && <Skeleton className="h-60" />}
      {data?.items.length === 0 && <p className="text-muted-foreground">{past ? "No past matches." : "No upcoming matches yet. Create the first one."}</p>}
      <ul className="space-y-3">{data?.items.map((m) => <li key={m.id}><Row match={m} /></li>)}</ul>
      {data && data.totalPages > 1 && (
        <div className="flex items-center gap-3">
          <Button variant="outline" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</Button>
          <span className="tabular-nums">Page {page + 1} of {data.totalPages}</span>
          <Button variant="outline" disabled={page + 1 >= data.totalPages} onClick={() => setPage(page + 1)}>Next</Button>
        </div>
      )}
    </div>
  );
}

function Row({ match: m }: { match: MatchListItem }) {
  const cancelled = m.status === "CANCELLED";
  return (
    <Link href={`/admin/matches/${m.id}`} className="flex items-center gap-4 rounded-xl border bg-card p-4 transition-colors outline-none hover:border-brand focus-visible:ring-3 focus-visible:ring-ring/50">
      <div className={cancelled ? "opacity-50" : ""}><DateBlock iso={m.startsAt} /></div>
      <div className="min-w-0 flex-1">
        <h2 className="font-display text-2xl leading-tight font-bold">{m.homeTeam} vs {m.awayTeam}</h2>
        <p className="text-sm text-muted-foreground">{formatDateTime(m.startsAt)} · {m.stadiumName}</p>
      </div>
      {cancelled ? <Badge variant="destructive" className="h-6">Cancelled</Badge>
        : m.openDiscountPercent > 0 ? <Badge className="h-6 bg-sale text-white">Sale on, {m.openDiscountPercent}%</Badge>
        : m.nextSaleStartsAt && <Badge variant="secondary" className="h-6 max-sm:hidden">Sale planned</Badge>}
    </Link>
  );
}
