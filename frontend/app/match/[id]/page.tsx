import { cn } from "cn";
import { ArrowLeft } from "lucide-react";
import type { Metadata } from "next";
import Link from "next/link";
import { notFound } from "next/navigation";
import { SaleCountdown } from "@/components/sale-countdown";
import { SeatPicker } from "@/components/seat-map/seat-picker";
import { buttonVariants } from "@/components/ui/button";
import { WaitingRoom } from "@/components/waiting-room";
import { ApiError, api } from "@/lib/api/client";
import { formatDateTime } from "@/lib/format";

type Props = { params: Promise<{ id: string }> };

async function loadMatch(id: string) {
  try {
    return await api.matchForPage(id);
  } catch (e) {
    // 400 = not a UUID. For a visitor that's the same thing: no such match.
    if (e instanceof ApiError && (e.status === 404 || e.status === 400)) notFound();
    throw e;
  }
}

/** Fetches the same URL as the page; Next sends only one request. */
export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const m = await loadMatch((await params).id);
  return { title: `${m.homeTeam} vs ${m.awayTeam}` };
}

export default async function MatchPage({ params }: Props) {
  const match = await loadMatch((await params).id);
  // Open sales are shown by the seat map, which reloads them every 10 s; this page can be a minute old.
  const nextSale = match.sales.some((s) => s.openNow) ? undefined
    : match.sales.filter((s) => new Date(s.startsAt).getTime() > Date.now()).sort((a, b) => a.startsAt.localeCompare(b.startsAt))[0];
  const cancelled = match.status === "CANCELLED";
  return (
    <>
      <section className="bg-brand text-white">
        <div className="wrap flex flex-wrap items-end justify-between gap-x-10 gap-y-6 pt-4 pb-8">
          <div>
            <Link href="/matches" className="inline-flex items-center gap-1 text-sm text-white/80 hover:text-white"><ArrowLeft aria-hidden="true" className="size-4" />All matches</Link>
            <h1 className="mt-3 font-display text-5xl leading-none font-bold text-balance sm:text-6xl">{match.homeTeam} vs {match.awayTeam}</h1>
            <p className="mt-3 text-white/85">{formatDateTime(match.startsAt)} · {match.stadium.name}</p>
          </div>
          {!cancelled && nextSale && (
            <div>
              <p className="mb-2 text-sm font-medium">{nextSale.discountPercent}% off, starting in</p>
              <SaleCountdown at={nextSale.startsAt} />
            </div>
          )}
        </div>
      </section>
      <div className="wrap">
        {cancelled ? (
          <div className="mt-8 max-w-2xl space-y-4">
            <h2 className="font-display text-3xl font-bold">This match was cancelled</h2>
            <p>If you paid for tickets, all of your money goes back to you. You don&apos;t have to do anything.</p>
            <Link href="/bookings" className={cn(buttonVariants({ variant: "outline" }))}>My bookings</Link>
          </div>
        ) : <WaitingRoom matchId={match.id}><SeatPicker match={match} /></WaitingRoom>}
      </div>
    </>
  );
}
