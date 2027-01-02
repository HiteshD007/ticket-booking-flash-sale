"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { BookingStatusBadge } from "@/components/booking-status-badge";
import { DateBlock } from "@/components/date-block";
import { MatchName, useMatch } from "@/components/match-name";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { api } from "@/lib/api/client";
import type { Booking } from "@/lib/api/types";
import { formatDateTime, formatMoney } from "@/lib/format";

export function BookingList() {
  const { data, error, refetch } = useQuery({ queryKey: ["bookings"], queryFn: api.bookings });

  if (error && !data) {
    return <p className="mt-6">{error.message} <Button variant="outline" size="sm" onClick={() => refetch()}>Try again</Button></p>;
  }
  if (!data) return <Skeleton className="mt-6 h-40" />;
  if (data.items.length === 0) {
    return <p className="mt-6 text-muted-foreground">Nothing here yet. <Link href="/matches" className="underline">Find a match</Link>.</p>;
  }
  return (
    <ul className="mt-6 space-y-3">
      {data.items.map((b) => <li key={b.id}><BookingRow booking={b} /></li>)}
    </ul>
  );
}

function BookingRow({ booking: b }: { booking: Booking }) {
  const match = useMatch(b.matchId);
  const over = b.status !== "CONFIRMED" && b.status !== "PENDING_PAYMENT";
  return (
    <Link href={`/booking/${b.id}`} className="flex items-center gap-4 rounded-xl border bg-card p-4 transition-colors outline-none hover:border-brand focus-visible:ring-3 focus-visible:ring-ring/50">
      <div className={over ? "opacity-50" : ""}>{match ? <DateBlock iso={match.startsAt} /> : <Skeleton className="h-20 w-16" />}</div>
      <div className="flex min-w-0 flex-1 flex-wrap items-center justify-between gap-x-4 gap-y-2">
        <div>
          <h2 className="font-display text-2xl leading-tight font-bold"><MatchName matchId={b.matchId} /></h2>
          <p className="text-sm text-muted-foreground">
            {b.seats.length} {b.seats.length === 1 ? "seat" : "seats"} · {formatMoney(b.totalAmount)} · booked {formatDateTime(b.createdAt)}
          </p>
        </div>
        <BookingStatusBadge status={b.status} />
      </div>
    </Link>
  );
}
