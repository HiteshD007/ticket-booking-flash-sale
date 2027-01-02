"use client";

import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api/client";

/** Bookings only carry a matchId. Every use for the same match shares one request (same query key). */
export function useMatch(matchId: string | undefined) {
  return useQuery({ queryKey: ["match", matchId], queryFn: () => api.match(matchId!), staleTime: 60_000, enabled: !!matchId }).data;
}

export function MatchName({ matchId }: { matchId: string }) {
  const data = useMatch(matchId);
  return <span>{data ? `${data.homeTeam} vs ${data.awayTeam}` : "Match"}</span>;
}
