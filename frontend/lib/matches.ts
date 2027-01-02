import type { MatchListItem } from "./api/types";
import { formatDay } from "./format";

/** Days in the order of the list, which is sorted by start. The day is the one in India. */
export function groupByDay(matches: MatchListItem[]) {
  const days = new Map<string, MatchListItem[]>();
  for (const m of matches) {
    const day = formatDay(m.startsAt);
    days.set(day, [...(days.get(day) ?? []), m]);
  }
  return [...days].map(([day, items]) => ({ day, items }));
}

/** Every word must appear somewhere, so "chennai oval" finds Chennai's matches at the Oval. */
export function filterMatches(matches: MatchListItem[], search: string, onSaleOnly: boolean) {
  const words = search.toLowerCase().split(/\s+/).filter(Boolean);
  return matches.filter((m) => {
    const text = `${m.homeTeam} ${m.awayTeam} ${m.stadiumName}`.toLowerCase();
    return (!onSaleOnly || m.openDiscountPercent > 0) && words.every((w) => text.includes(w));
  });
}

const MATCH_MS = 3 * 3_600_000; // about one T20 match

/** Matches you can't both watch. Includes the match itself. */
export const atSameTime = (matches: MatchListItem[], match: MatchListItem) =>
  matches.filter((m) => Math.abs(new Date(m.startsAt).getTime() - new Date(match.startsAt).getTime()) < MATCH_MS);
