"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { BookingStatusBadge } from "@/components/booking-status-badge";
import { MatchName } from "@/components/match-name";
import { Button } from "@/components/ui/button";
import { Card, CardAction, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { api } from "@/lib/api/client";
import { formatDateTime, formatMoney } from "@/lib/format";

export function BookingList() {
  const { data, error, refetch } = useQuery({ queryKey: ["bookings"], queryFn: api.bookings });

  if (error && !data) {
    return <p className="mt-6">{error.message} <Button variant="outline" size="sm" onClick={() => refetch()}>Try again</Button></p>;
  }
  if (!data) return <Skeleton className="mt-6 h-40" />;
  if (data.items.length === 0) {
    return <p className="mt-6 text-muted-foreground">Nothing here yet. <Link href="/" className="underline">Find a match</Link>.</p>;
  }
  return (
    <ul className="mt-6 space-y-3">
      {data.items.map((b) => (
        <li key={b.id}>
          <Link href={`/booking/${b.id}`} className="block rounded-xl outline-none focus-visible:ring-3 focus-visible:ring-ring/50">
            <Card className="transition-colors hover:bg-muted/50">
              <CardHeader>
                <CardTitle><MatchName matchId={b.matchId} /></CardTitle>
                <CardDescription>
                  {b.seats.length} {b.seats.length === 1 ? "seat" : "seats"} · {formatMoney(b.totalAmount)} · booked {formatDateTime(b.createdAt)}
                </CardDescription>
                <CardAction><BookingStatusBadge status={b.status} /></CardAction>
              </CardHeader>
            </Card>
          </Link>
        </li>
      ))}
    </ul>
  );
}
