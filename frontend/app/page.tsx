import { ArrowRight } from "lucide-react";
import { cn } from "cn";
import Link from "next/link";
import { connection } from "next/server";
import { FixtureCard } from "@/components/fixture-card";
import { GroundArt } from "@/components/ground-art";
import { SaleCountdown } from "@/components/sale-countdown";
import { buttonVariants } from "@/components/ui/button";
import { api } from "@/lib/api/client";
import type { MatchListItem } from "@/lib/api/types";
import { formatDateTime } from "@/lib/format";
import { atSameTime } from "@/lib/matches";

const MORE = 6; // the full list is on /matches

const RULES = [
  ["Up to 6 seats", "per person for each match"],
  ["Held for 10 minutes", "from the moment you check out"],
  ["Live seat map", "see seats go as others book them"],
] as const;

export default async function HomePage() {
  // Rendered per request, but the data is shared for 60 s (lib/api). Not prerendered at build time, because
  // the image is built without a backend to ask.
  await connection();
  const [matches, top] = await Promise.all([
    api.upcomingMatches(),
    api.topMatches().catch(() => []), // an extra: the page works without it
  ]);
  const soldById = new Map(top.map((t) => [t.match.id, t.seatsSold]));
  // An open sale is why most people come; otherwise the next match.
  const featured = matches.find((m) => m.openDiscountPercent > 0) ?? matches[0];
  // People can only go to one of them, so none gets the big banner.
  const together = featured ? atSameTime(matches, featured) : [];
  const others = matches.filter((m) => !together.includes(m));

  return (
    <>
      {together.length > 1 ? <SameTime matches={together} soldById={soldById} /> : featured ? <Hero match={featured} sold={soldById.get(featured.id)} /> : (
        <section className="bg-brand text-white">
          <div className="wrap py-20">
            <h1 className="font-display text-5xl font-bold">No matches scheduled yet</h1>
            <p className="mt-3 text-lg text-white/80">New matches appear here as soon as they are announced.</p>
          </div>
        </section>
      )}
      <dl className="wrap grid gap-x-10 gap-y-5 py-8 sm:grid-cols-3">
        {RULES.map(([name, text]) => (
          <div key={name}>
            <dt className="font-display text-2xl font-bold">{name}</dt>
            <dd className="text-muted-foreground">{text}</dd>
          </div>
        ))}
      </dl>
      {others.length > 0 && (
        <section className="wrap pt-6">
          <div className="flex flex-wrap items-baseline justify-between gap-3">
            <h2 className="font-display text-3xl font-bold">More matches</h2>
            <Link href="/matches" className="font-medium underline underline-offset-4">See all {matches.length} matches</Link>
          </div>
          <ul className="mt-5 grid gap-4 lg:grid-cols-2">
            {others.slice(0, MORE).map((m) => <li key={m.id}><FixtureCard match={m} sold={soldById.get(m.id)} /></li>)}
          </ul>
        </section>
      )}
    </>
  );
}

function SameTime({ matches, soldById }: { matches: MatchListItem[]; soldById: Map<string, number> }) {
  return (
    <section className="relative isolate overflow-hidden bg-brand text-white">
      <GroundArt className="h-44 w-full sm:h-56 lg:absolute lg:inset-y-0 lg:right-0 lg:-z-10 lg:h-full lg:w-[56%] lg:opacity-40" />
      <div className="wrap pt-6 pb-12 lg:py-16">
        <h1 className="font-display text-6xl leading-[0.95] font-bold text-balance sm:text-7xl">Which match is yours?</h1>
        <p className="mt-4 max-w-xl text-lg text-white/85">{matches.length} matches are on at the same time. Pick the one you want to see.</p>
        <ul className="mt-8 grid gap-4 md:grid-cols-2">{matches.map((m) => <li key={m.id}><FixtureCard match={m} sold={soldById.get(m.id)} /></li>)}</ul>
      </div>
    </section>
  );
}

function Hero({ match: m, sold }: { match: MatchListItem; sold?: number }) {
  return (
    <section className="relative isolate overflow-hidden bg-brand text-white">
      <GroundArt className="h-60 w-full sm:h-80 lg:absolute lg:inset-y-0 lg:right-0 lg:-z-10 lg:h-full lg:w-[56%]" />
      <div className="wrap pt-6 pb-12 lg:flex lg:min-h-[36rem] lg:flex-col lg:justify-center lg:py-16">
        <div className="lg:max-w-lg">
          <h1 className="font-display text-6xl leading-[0.95] font-bold text-balance sm:text-7xl lg:text-8xl">{m.homeTeam} vs {m.awayTeam}</h1>
          <p className="mt-5 text-lg">{formatDateTime(m.startsAt)}<br /><span className="text-white/80">{m.stadiumName}{sold ? ` · ${sold.toLocaleString("en-IN")} seats sold` : ""}</span></p>
          {m.openDiscountPercent > 0 ? (
            <p className="mt-7 w-fit rounded-lg bg-sale px-4 py-2 font-display text-3xl font-bold">Sale on now: up to {m.openDiscountPercent}% off</p>
          ) : m.nextSaleStartsAt && (
            <div className="mt-7">
              <p className="mb-2 font-medium">Flash sale starts in</p>
              <SaleCountdown at={m.nextSaleStartsAt} />
            </div>
          )}
          <Link href={`/match/${m.id}`} className={cn(buttonVariants({ size: "lg" }), "mt-8 bg-white text-brand hover:bg-white/85")}>
            Choose your seats <ArrowRight aria-hidden="true" />
          </Link>
        </div>
      </div>
    </section>
  );
}
