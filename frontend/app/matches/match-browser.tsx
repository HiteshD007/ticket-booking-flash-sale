"use client";

import { useState } from "react";
import { FixtureCard } from "@/components/fixture-card";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import type { MatchListItem } from "@/lib/api/types";
import { filterMatches, groupByDay } from "@/lib/matches";

export function MatchBrowser({ matches }: { matches: MatchListItem[] }) {
  const [search, setSearch] = useState("");
  const [onSale, setOnSale] = useState(false);
  const found = filterMatches(matches, search, onSale);
  if (matches.length === 0) return <p className="mt-6 text-lg text-muted-foreground">No matches yet. New ones appear here as soon as they are announced.</p>;
  return (
    <>
      <div className="mt-6 flex flex-wrap gap-3">
        <Input type="search" aria-label="Search teams or stadiums" placeholder="Search teams or stadiums" className="h-10 max-w-sm bg-card md:text-base" value={search} onChange={(e) => setSearch(e.target.value)} />
        <Button variant={onSale ? "default" : "outline"} aria-pressed={onSale} onClick={() => setOnSale(!onSale)}>On sale now</Button>
      </div>
      <p aria-live="polite" className="sr-only">{found.length} matches</p>
      {found.length === 0 && (
        <p className="mt-8">{search.trim() ? `No match found for “${search.trim()}”.` : "No match is on sale right now."} <Button variant="link" className="px-0" onClick={() => { setSearch(""); setOnSale(false); }}>Show all matches</Button></p>
      )}
      {groupByDay(found).map(({ day, items }) => (
        <section key={day} className="mt-8">
          <h2 className="font-display text-2xl font-bold">{day}</h2>
          <ul className="mt-3 grid gap-4 lg:grid-cols-2">{items.map((m) => <li key={m.id}><FixtureCard match={m} timeOnly /></li>)}</ul>
        </section>
      ))}
    </>
  );
}
