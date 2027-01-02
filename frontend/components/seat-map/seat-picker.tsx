"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeft, X } from "lucide-react";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useMemo, useState } from "react";
import { toast } from "sonner";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardFooter, CardHeader, CardTitle } from "@/components/ui/card";
import { Separator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import { ApiError, api } from "@/lib/api/client";
import { useSession } from "@/lib/api/use-session";
import type { MatchDetail, Sale } from "@/lib/api/types";
import { createCheckoutKeys, isUnclear } from "@/lib/checkout-key";
import { formatCountdown, formatDateTime, formatMoney, titleCase } from "@/lib/format";
import { keepSeats, loginUrl, takeKeptSeats } from "@/lib/login-redirect";
import { useMillisLeft } from "@/lib/use-millis-left";
import { useLiveSeats } from "@/lib/seats/live";
import { seatPrice } from "@/lib/seats/pricing";
import { SeatStatus, countAvailable, statusAt } from "@/lib/seats/status";
import { BlockView, type SeatRef } from "./block-view";
import { type BlockInfo, StadiumOverview } from "./stadium-overview";

const MAX_SEATS = 6; // R1; the server enforces it
const SEAT_LEGEND = [["Available", "bg-seat-available"], ["Selected", "bg-seat-selected"], ["Held", "bg-seat-held"], ["Booked", "bg-seat-booked"], ["Not for sale", "bg-seat-blocked"]] as const;
const BLOCK_LEGEND = [["Plenty of seats", "bg-seat-available"], ["Filling up", "bg-seat-filling"], ["Almost gone", "bg-seat-held"], ["Sold out", "bg-seat-booked"], ["Your seats", "bg-seat-selected"]] as const;

export function SeatPicker({ match }: { match: MatchDetail }) {
  const router = useRouter();
  const queryClient = useQueryClient();
  const { stadium } = match;
  const statusKey = useMemo(() => ["seat-status", match.id], [match.id]);

  // Three requests because the data changes at three speeds (D-008).
  const layout = useQuery({
    queryKey: ["layout", stadium.id, stadium.layoutVersion],
    queryFn: () => api.layout(stadium.id, stadium.layoutVersion),
    staleTime: Infinity,
  });
  const prices = useQuery({ queryKey: ["prices", match.id], queryFn: () => api.prices(match.id), refetchInterval: 10_000 });
  // Changes arrive over the WebSocket. The 30 s reload repairs a lost message (D-027); no socket → poll every 2 s.
  const { live, applyRecent } = useLiveSeats(match.id);
  const status = useQuery({
    queryKey: statusKey,
    queryFn: async ({ signal }) => applyRecent(await api.seatStatus(match.id, signal)),
    refetchInterval: live ? 30_000 : 2_000,
  });

  const [openBlockId, setOpenBlockId] = useState<string | null>(null);
  const [selected, setSelected] = useState<ReadonlySet<number>>(new Set()); // local only: nothing is held until checkout (D-004)
  const [hover, setHover] = useState<{ ref: SeatRef; x: number; y: number } | null>(null);
  const [checkoutKeys] = useState(() => createCheckoutKeys());

  const seatsByIndex = useMemo(() => {
    const m = new Map<number, SeatRef & { standName: string }>();
    for (const stand of layout.data?.stands ?? [])
      for (const block of stand.blocks)
        for (const row of block.rows)
          for (const seat of row.seats) m.set(seat.index, { seat, rowLabel: row.label, block, standName: stand.name });
    return m;
  }, [layout.data]);

  const activeByBlock = useMemo(() => (layout.data?.stands ?? []).flatMap((s) => s.blocks)
    .map((b) => ({ id: b.id, seats: b.rows.flatMap((r) => r.seats.filter((s) => s.active).map((s) => s.index)) })), [layout.data]);

  const blockInfo = useMemo(() => new Map<string, BlockInfo>(activeByBlock.map(({ id, seats }) => [id, {
    total: seats.length,
    available: status.data ? countAvailable(status.data, seats) : 0,
    selected: seats.filter((i) => selected.has(i)).length,
  }])), [activeByBlock, status.data, selected]);

  const blockPrices = useMemo(() => new Map(prices.data?.blocks.map((b) => [b.blockId, b])), [prices.data]);
  // Cheapest block per tier: a quick answer to "what does it cost?", also on phones, where the map has no prices.
  const tierPrices = useMemo(() => {
    const cheapest = new Map<string, number>();
    for (const b of prices.data?.blocks ?? []) cheapest.set(b.tier, Math.min(cheapest.get(b.tier) ?? Infinity, b.blockFinalPrice));
    return [...cheapest].sort((a, b) => a[1] - b[1]);
  }, [prices.data]);
  const basePrice = useMemo(() => new Map(prices.data?.blocks.map((b) => [b.blockId, b.basePrice])), [prices.data]);
  const priceOf = (ref: SeatRef) => {
    const base = basePrice.get(ref.block.id);
    return base === undefined ? null : { base, ...seatPrice(base, prices.data!.activeSales, ref.block.id, ref.seat.index) };
  };

  // Browsing and picking need no login; checkout does. The selection is kept for the way back.
  const session = useSession();
  const logInFirst = () => {
    keepSeats(match.id, [...selected]);
    router.push(loginUrl(`/match/${match.id}`));
  };
  useEffect(() => {
    const kept = takeKeptSeats(match.id);
    if (kept.length === 0) return;
    setSelected(new Set(kept));
    toast.info("Your seats are still selected. Press Checkout to hold them.");
  }, [match.id]);

  const checkout = useMutation({
    mutationFn: (seats: number[]) => api.checkout(match.id, seats, checkoutKeys.keyFor(seats)),
    onSuccess: (booking) => {
      checkoutKeys.settle();
      queryClient.setQueryData(["booking", booking.id], booking);
      router.push(`/booking/${booking.id}`);
    },
    onError: (e) => {
      checkoutKeys.settle(e);
      if (e instanceof ApiError && e.status === 401) {
        logInFirst(); // the session ended in the meantime
      } else if (e instanceof ApiError && e.code === "SEATS_UNAVAILABLE") {
        toast.error("Someone just took one of your seats. Pick another.");
        queryClient.invalidateQueries({ queryKey: statusKey }); // the effect below drops the taken ones
      } else if (e instanceof ApiError && e.code === "NOT_ADMITTED") {
        toast.error(e.message); // the waiting room takes over from here
        queryClient.invalidateQueries({ queryKey: ["waiting-room", match.id] });
        queryClient.invalidateQueries({ queryKey: ["waiting-place", match.id] });
      } else {
        toast.error(e.message, isUnclear(e) ? { description: "It's safe to press Checkout again." } : undefined);
      }
    },
  });

  // Seats someone else took leave the selection. Not during or after our own checkout: then they're HELD by us.
  const ownCheckout = checkout.isPending || checkout.isSuccess;
  useEffect(() => {
    if (!status.data || ownCheckout) return;
    const taken = [...selected].filter((i) => statusAt(status.data, i) !== SeatStatus.AVAILABLE);
    if (taken.length === 0) return;
    setSelected(new Set([...selected].filter((i) => !taken.includes(i))));
    toast.warning(taken.length === 1 ? "A seat you picked was just taken." : `${taken.length} seats you picked were just taken.`);
  }, [status.data, selected, ownCheckout]);

  const toggle = useCallback((index: number) => {
    if (ownCheckout) return;
    if (selected.has(index)) setSelected(new Set([...selected].filter((i) => i !== index)));
    else if (selected.size >= MAX_SEATS) toast.info(`You can book up to ${MAX_SEATS} seats.`);
    else setSelected(new Set([...selected, index]));
  }, [selected, ownCheckout]);

  const openBlock = useCallback((id: string) => setOpenBlockId(id), []);

  const failed = [layout, prices, status].find((q) => q.error && !q.data);
  if (failed) {
    return (
      <Alert className="mt-6">
        <AlertTitle>The seat map couldn&apos;t load</AlertTitle>
        <AlertDescription>
          {failed.error!.message}
          <Button variant="outline" size="sm" className="mt-2" onClick={() => failed.refetch()}>Try again</Button>
        </AlertDescription>
      </Alert>
    );
  }
  if (!layout.data || !prices.data || !status.data) return <Skeleton className="mt-6 h-[28rem]" />;

  const open = openBlockId ? layout.data.stands.flatMap((s) => s.blocks.map((block) => ({ stand: s, block }))).find((b) => b.block.id === openBlockId) : undefined;
  const chosen = [...selected].sort((a, b) => a - b).map((i) => seatsByIndex.get(i)!).map((ref) => ({ ref, price: priceOf(ref) }));
  const total = chosen.reduce((sum, c) => sum + Math.round((c.price?.finalPrice ?? 0) * 100), 0) / 100;
  const hoverPrice = hover && priceOf(hover.ref);
  const checkoutButton = (
    <Button size="lg" className="w-full" disabled={selected.size === 0 || ownCheckout} onClick={() => (session.status === "signed-out" ? logInFirst() : checkout.mutate([...selected]))}>
      {ownCheckout ? "Holding your seats…" : session.status === "signed-out" ? "Log in to check out" : "Checkout"}
    </Button>
  );

  return (
    <div className={`mt-6 grid gap-6 grid-cols-[minmax(0,1fr)] lg:grid-cols-[minmax(0,1fr)_21rem] ${selected.size > 0 ? "max-lg:pb-24" : ""}`}>
      <section data-live={live}>
        {prices.data.activeSales.map((s) => (
          <OpenSale key={s.id} sale={s} />
        ))}
        {status.isError && <p className="mb-2 text-sm text-destructive">Live seat updates are paused. Reconnecting…</p>}
        <div className="rounded-xl border bg-card p-3 sm:p-5">
        <div className="mb-4 flex min-h-10 flex-wrap items-center gap-x-4 gap-y-2">
          {open ? (
            <>
              <Button variant="outline" size="sm" onClick={() => { setOpenBlockId(null); setHover(null); }}><ArrowLeft aria-hidden="true" />All blocks</Button>
              <h2 className="font-display text-2xl font-bold">{open.stand.name} · Block {open.block.code}</h2>
              <span className="text-sm text-muted-foreground">{titleCase(open.block.tier)}{open.block.covered && " · covered"}{open.stand.gateNumber && ` · gate ${open.stand.gateNumber}`}</span>
            </>
          ) : <h2 className="font-display text-2xl font-bold">Choose a block</h2>}
          <span className="ml-auto flex items-center gap-2 text-sm text-muted-foreground">
            <span className={`size-2 rounded-full ${live ? "bg-seat-available motion-safe:animate-pulse" : "bg-seat-held"}`} />
            {live ? "Live" : "Updating every few seconds"}
          </span>
        </div>
        {open
          ? <BlockView block={open.block} status={status.data} selected={selected} onToggle={toggle} onHover={setHover} />
          : <StadiumOverview layout={layout.data} info={blockInfo} prices={blockPrices} onOpen={openBlock} />}
        {!open && tierPrices.length > 0 && (
          <ul className="mt-4 flex flex-wrap gap-x-8 gap-y-2 border-t pt-4">
            {tierPrices.map(([tier, price]) => (
              <li key={tier}><span className="text-sm text-muted-foreground">{titleCase(tier)} from</span><br /><span className="font-display text-2xl leading-tight font-bold">{formatMoney(price)}</span></li>
            ))}
          </ul>
        )}
        <ul className="mt-4 flex flex-wrap gap-x-4 gap-y-2 border-t pt-4 text-sm text-muted-foreground">
          {(open ? SEAT_LEGEND : BLOCK_LEGEND).map(([label, color]) => <li key={label} className="flex items-center gap-1.5"><span className={`size-3 rounded-full ${color}`} />{label}</li>)}
          {open && <li className="flex items-center gap-1.5"><span className="size-3 rounded-full border-2 border-foreground" />VIP or wheelchair seat</li>}
        </ul>
        </div>
      </section>

      <Card className="h-fit lg:sticky lg:top-6">
        <CardHeader><CardTitle className="text-2xl font-bold">Your seats ({selected.size}/{MAX_SEATS})</CardTitle></CardHeader>
        <CardContent>
          {chosen.length === 0 ? <p className="text-base text-muted-foreground">Open a block and pick your seats.</p> : (
            <>
              <ul className="space-y-2 text-sm">
                {chosen.map(({ ref, price }) => (
                  <li key={ref.seat.index} className="flex items-center justify-between gap-2">
                    <span><span className="text-base font-semibold">Row {ref.rowLabel}, seat {ref.seat.number}</span><br /><span className="text-muted-foreground">{ref.standName} · Block {ref.block.code}</span></span>
                    <span className="flex items-center gap-1 tabular-nums">
                      {price ? <span className="text-right text-base font-medium">{formatMoney(price.finalPrice)}{price.discountPercent > 0 && <><br /><s className="text-sm font-normal text-muted-foreground">{formatMoney(price.base)}</s></>}</span> : "No price"}
                      <Button variant="ghost" size="icon-sm" disabled={ownCheckout} onClick={() => toggle(ref.seat.index)}
                              aria-label={`Remove row ${ref.rowLabel} seat ${ref.seat.number}`}><X aria-hidden="true" /></Button>
                    </span>
                  </li>
                ))}
              </ul>
              <Separator className="my-3" />
              <p className="flex items-baseline justify-between"><span className="text-base font-medium">Total</span><span className="font-display text-3xl font-bold tabular-nums">{formatMoney(total)}</span></p>
            </>
          )}
        </CardContent>
        <CardFooter className="flex-col items-stretch gap-2">
          <div className={selected.size > 0 ? "max-lg:hidden" : ""}>{checkoutButton}</div>
          <p className="text-sm text-muted-foreground">Seats are held for 10 minutes once you check out.</p>
        </CardFooter>
      </Card>

      {/* Phones: the card is below the map, so the total and the button stay in reach. */}
      {selected.size > 0 && (
        <div className="fixed inset-x-0 bottom-0 z-10 flex items-center gap-4 border-t bg-card px-4 pt-3 pb-[max(0.75rem,env(safe-area-inset-bottom))] lg:hidden">
          <p className="text-sm whitespace-nowrap text-muted-foreground">{selected.size} selected<br /><span className="font-display text-2xl leading-none font-bold text-foreground tabular-nums">{formatMoney(total)}</span></p>
          <div className="flex-1">{checkoutButton}</div>
        </div>
      )}

      {hover && (
        <div role="tooltip" style={{ left: hover.x, top: hover.y - 8 }}
             className="pointer-events-none fixed z-20 -translate-x-1/2 -translate-y-full rounded-lg bg-brand px-3 py-2 text-sm text-white shadow-lg">
          <p className="font-medium">Row {hover.ref.rowLabel} · Seat {hover.ref.seat.number}</p>
          <p>{selected.has(hover.ref.seat.index) ? "Selected" : titleCase(["AVAILABLE", "HELD", "BOOKED", "NOT_FOR_SALE"][statusAt(status.data, hover.ref.seat.index)]!)}
            {hover.ref.seat.type !== "STANDARD" && ` · ${hover.ref.seat.type === "VIP" ? "VIP" : titleCase(hover.ref.seat.type)}`}</p>
          <p>{hoverPrice ? <>{formatMoney(hoverPrice.finalPrice)}{hoverPrice.discountPercent > 0 && <> <s className="opacity-60">{formatMoney(hoverPrice.base)}</s> {hoverPrice.discountPercent}% off</>}</> : "No price yet"}</p>
        </div>
      )}
    </div>
  );
}

function OpenSale({ sale }: { sale: Sale }) {
  const left = useMillisLeft()(sale.endsAt);
  return (
    <p className="mb-3 flex flex-wrap items-baseline gap-x-3 rounded-xl bg-sale px-4 py-3 text-white">
      <strong className="font-display text-3xl leading-none font-bold">{sale.discountPercent}% off</strong>
      <span className="font-medium">{sale.name}{sale.scope !== "ALL" && " (selected seats)"}</span>
      <span className="sm:ml-auto">{left < 3_600_000 ? <>ends in <strong className="tabular-nums">{formatCountdown(left)}</strong></> : `until ${formatDateTime(sale.endsAt)}`}</span>
    </p>
  );
}
