import Link from "next/link";
import { connection } from "next/server";
import { Badge } from "@/components/ui/badge";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { api } from "@/lib/api/client";
import { formatDateTime } from "@/lib/format";

export default async function HomePage() {
  // Rendered per request, but the data is shared for 60 s (lib/api). Not prerendered at build time, because
  // the image is built without a backend to ask.
  await connection();
  const [matches, top] = await Promise.all([
    api.upcomingMatches(),
    api.topMatches().catch(() => []), // an extra: the page works without it
  ]);
  const soldById = new Map(top.map((t) => [t.match.id, t.seatsSold]));

  return (
    <>
      <h1 className="text-2xl font-semibold tracking-tight">Upcoming matches</h1>
      {matches.items.length === 0 && <p className="mt-4 text-muted-foreground">No matches scheduled yet.</p>}
      <ul className="mt-6 grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
        {matches.items.map((m) => (
          <li key={m.id}>
            <Link href={`/match/${m.id}`} className="block rounded-xl outline-none focus-visible:ring-3 focus-visible:ring-ring/50">
              <Card className="h-full transition-colors hover:bg-muted/50">
                <CardHeader>
                  <CardTitle>{m.homeTeam} vs {m.awayTeam}</CardTitle>
                  <CardDescription>{formatDateTime(m.startsAt)}<br />{m.stadiumName}</CardDescription>
                </CardHeader>
                <CardContent className="flex flex-wrap items-center gap-2 text-sm">
                  {m.openDiscountPercent > 0
                    ? <Badge>Sale: up to {m.openDiscountPercent}% off</Badge>
                    : m.nextSaleStartsAt && <span className="text-muted-foreground">Next sale: {formatDateTime(m.nextSaleStartsAt)}</span>}
                  {soldById.has(m.id) && <Badge variant="secondary">Top seller · {soldById.get(m.id)} sold</Badge>}
                </CardContent>
              </Card>
            </Link>
          </li>
        ))}
      </ul>
    </>
  );
}
