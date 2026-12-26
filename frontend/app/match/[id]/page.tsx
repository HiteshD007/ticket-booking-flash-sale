import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { SeatPicker } from "@/components/seat-map/seat-picker";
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
  return (
    <>
      <h1 className="text-2xl font-semibold tracking-tight">{match.homeTeam} vs {match.awayTeam}</h1>
      <p className="mt-1 text-muted-foreground">{formatDateTime(match.startsAt)} · {match.stadium.name}</p>
      <WaitingRoom matchId={match.id}><SeatPicker match={match} /></WaitingRoom>
    </>
  );
}
