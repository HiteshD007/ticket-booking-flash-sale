import { ArrowRight } from "lucide-react";
import { cn } from "cn";
import Link from "next/link";
import { connection } from "next/server";
import { DateBlock } from "@/components/date-block";
import { GroundArt } from "@/components/ground-art";
import { SaleCountdown } from "@/components/sale-countdown";
import { Badge } from "@/components/ui/badge";
import { buttonVariants } from "@/components/ui/button";
import { api } from "@/lib/api/client";
import type { MatchListItem } from "@/lib/api/types";
import { formatDateTime } from "@/lib/format";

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
  const featured = matches.items.find((m) => m.openDiscountPercent > 0) ?? matches.items[0];
  const others = matches.items.filter((m) => m !== featured);

  return (
    <>
      {featured ? <Hero match={featured} sold={soldById.get(featured.id)} /> : (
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
          <h2 className="font-display text-3xl font-bold">More matches</h2>
          <ul className="mt-5 grid gap-4 lg:grid-cols-2">
            {others.map((m) => <li key={m.id}><Fixture match={m} sold={soldById.get(m.id)} /></li>)}
          </ul>
        </section>
      )}
    </>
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

function Fixture({ match: m, sold }: { match: MatchListItem; sold?: number }) {
  return (
    <Link href={`/match/${m.id}`} className="group flex h-full items-center gap-4 rounded-xl border bg-card p-4 transition-colors outline-none hover:border-brand focus-visible:ring-3 focus-visible:ring-ring/50">
      <DateBlock iso={m.startsAt} />
      <div className="min-w-0 flex-1">
        <h3 className="font-display text-2xl leading-tight font-bold">{m.homeTeam} vs {m.awayTeam}</h3>
        <p className="text-sm text-muted-foreground">{formatDateTime(m.startsAt)} · {m.stadiumName}</p>
        <div className="mt-2 flex flex-wrap items-center gap-2 text-sm empty:hidden">
          {m.openDiscountPercent > 0
            ? <Badge className="h-6 bg-sale text-white">Up to {m.openDiscountPercent}% off now</Badge>
            : m.nextSaleStartsAt && <span>Sale starts {formatDateTime(m.nextSaleStartsAt)}</span>}
          {sold !== undefined && <Badge variant="secondary" className="h-6">Top seller · {sold.toLocaleString("en-IN")} sold</Badge>}
        </div>
      </div>
      <ArrowRight aria-hidden="true" className="size-5 shrink-0 text-muted-foreground transition-transform motion-safe:group-hover:translate-x-1" />
    </Link>
  );
}
