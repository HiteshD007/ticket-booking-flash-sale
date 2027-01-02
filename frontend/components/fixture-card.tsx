import { ArrowRight } from "lucide-react";
import Link from "next/link";
import { DateBlock } from "@/components/date-block";
import { Badge } from "@/components/ui/badge";
import type { MatchListItem } from "@/lib/api/types";
import { formatDateTime, formatTime } from "@/lib/format";

/** `timeOnly`: the day is already in the heading above it. */
export function FixtureCard({ match: m, sold, timeOnly = false }: { match: MatchListItem; sold?: number; timeOnly?: boolean }) {
  return (
    <Link href={`/match/${m.id}`} className="group flex h-full items-center gap-4 rounded-xl border bg-card p-4 text-foreground transition-colors outline-none hover:border-brand focus-visible:ring-3 focus-visible:ring-ring/50">
      {!timeOnly && <DateBlock iso={m.startsAt} />}
      <div className="min-w-0 flex-1">
        <h3 className="font-display text-2xl leading-tight font-bold">{m.homeTeam} vs {m.awayTeam}</h3>
        <p className="text-sm text-muted-foreground">{timeOnly ? formatTime(m.startsAt) : formatDateTime(m.startsAt)} · {m.stadiumName}</p>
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
