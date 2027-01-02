"use client";

import Link from "next/link";
import { Badge } from "@/components/ui/badge";
import { buttonVariants } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { FormError } from "./form";
import { useStadiums } from "./use-admin";

export function StadiumList() {
  const { data, error } = useStadiums();
  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="font-display text-4xl font-bold">Stadiums</h1>
        <Link href="/admin/stadiums/new" className={buttonVariants()}>New stadium</Link>
      </div>
      <FormError error={error} />
      {!data && !error && <Skeleton className="h-40" />}
      {data?.length === 0 && <p className="text-muted-foreground">No stadiums yet. Create one before your first match.</p>}
      <ul className="space-y-3">
        {data?.map((s) => (
          <li key={s.id}>
            <Link href={`/admin/stadiums/${s.id}`} className="flex flex-wrap items-center justify-between gap-3 rounded-xl border bg-card p-4 transition-colors outline-none hover:border-brand focus-visible:ring-3 focus-visible:ring-ring/50">
              <div>
                <h2 className="font-display text-2xl leading-tight font-bold">{s.name}</h2>
                <p className="text-sm text-muted-foreground">{[s.state, s.country].filter(Boolean).join(", ")}</p>
              </div>
              {s.totalCapacity > 0 ? <span className="tabular-nums">{s.totalCapacity.toLocaleString("en-IN")} seats</span> : <Badge variant="destructive" className="h-6">No seats yet</Badge>}
            </Link>
          </li>
        ))}
      </ul>
    </div>
  );
}
