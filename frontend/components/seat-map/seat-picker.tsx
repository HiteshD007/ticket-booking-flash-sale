"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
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
import type { MatchDetail } from "@/lib/api/types";
import { createCheckoutKeys, isUnclear } from "@/lib/checkout-key";
import { formatMoney, titleCase } from "@/lib/format";
import { keepSeats, loginUrl, takeKeptSeats } from "@/lib/login-redirect";
import { useLiveSeats } from "@/lib/seats/live";
import { seatPrice } from "@/lib/seats/pricing";
import { SeatStatus, countAvailable, statusAt } from "@/lib/seats/status";
import { BlockView, type SeatRef } from "./block-view";
import { type BlockInfo, StadiumOverview } from "./stadium-overview";

const MAX_SEATS = 6; // R1; the server enforces it
const LEGEND = [["Available", "bg-seat-available"], ["Selected", "bg-seat-selected"], ["Held", "bg-seat-held"], ["Booked", "bg-seat-booked"], ["Not for sale", "bg-seat-blocked"]] as const;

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

  return (
    <div className="mt-6 grid gap-6 grid-cols-[minmax(0,1fr)] lg:grid-cols-[minmax(0,1fr)_20rem]">
      <section data-live={live}>
        {prices.data.activeSales.map((s) => (
          <p key={s.id} className="mb-2 rounded-md bg-seat-available/10 px-3 py-2 text-sm">
            <strong>{s.discountPercent}% off</strong> · {s.name}{s.scope !== "ALL" && " (selected seats)"}
          </p>
        ))}
        {status.isError && <p className="mb-2 text-sm text-destructive">Live seat updates are paused. Reconnecting…</p>}
        <div className="mb-3 flex min-h-8 items-center gap-3">
          {open ? (
            <>
              <Button variant="outline" size="sm" onClick={() => { setOpenBlockId(null); setHover(null); }}>← All blocks</Button>
              <h2 className="font-medium">{open.stand.name} · Block {open.block.code}</h2>
              <span className="text-sm text-muted-foreground">{titleCase(open.block.tier)}{open.block.covered && " · covered"}</span>
            </>
          ) : <h2 className="font-medium">Choose a block</h2>}
        </div>
        {open
          ? <BlockView block={open.block} status={status.data} selected={selected} onToggle={toggle} onHover={setHover} />
          : <StadiumOverview layout={layout.data} info={blockInfo} onOpen={openBlock} />}
        <ul className="mt-4 flex flex-wrap gap-4 text-sm text-muted-foreground">
          {LEGEND.map(([label, color]) => <li key={label} className="flex items-center gap-1.5"><span className={`size-3 rounded-full ${color}`} />{label}</li>)}
          <li className="flex items-center gap-1.5"><span className="size-3 rounded-full border-2 border-foreground" />Special seat</li>
        </ul>
      </section>

      <Card className="h-fit lg:sticky lg:top-6">
        <CardHeader><CardTitle>Your seats ({selected.size}/{MAX_SEATS})</CardTitle></CardHeader>
        <CardContent>
          {chosen.length === 0 ? <p className="text-sm text-muted-foreground">Open a block and pick your seats.</p> : (
            <>
              <ul className="space-y-2 text-sm">
                {chosen.map(({ ref, price }) => (
                  <li key={ref.seat.index} className="flex items-center justify-between gap-2">
                    <span>{ref.block.code} · Row {ref.rowLabel} · Seat {ref.seat.number}</span>
                    <span className="flex items-center gap-1 tabular-nums">
                      {price ? formatMoney(price.finalPrice) : "No price"}
                      <Button variant="ghost" size="icon-xs" disabled={ownCheckout} onClick={() => toggle(ref.seat.index)}
                              aria-label={`Remove row ${ref.rowLabel} seat ${ref.seat.number}`}>×</Button>
                    </span>
                  </li>
                ))}
              </ul>
              <Separator className="my-3" />
              <p className="flex justify-between font-medium"><span>Total</span><span className="tabular-nums">{formatMoney(total)}</span></p>
            </>
          )}
        </CardContent>
        <CardFooter className="flex-col items-stretch gap-2">
          <Button size="lg" disabled={selected.size === 0 || ownCheckout} onClick={() => (session.status === "signed-out" ? logInFirst() : checkout.mutate([...selected]))}>
            {ownCheckout ? "Holding your seats…" : session.status === "signed-out" ? "Log in to check out" : "Checkout"}
          </Button>
          <p className="text-xs text-muted-foreground">Seats are held for 10 minutes once you check out.</p>
        </CardFooter>
      </Card>

      {hover && (
        <div role="tooltip" style={{ left: hover.x, top: hover.y - 8 }}
             className="pointer-events-none fixed z-10 -translate-x-1/2 -translate-y-full rounded-md bg-foreground px-3 py-2 text-xs text-background">
          <p className="font-medium">Row {hover.ref.rowLabel} · Seat {hover.ref.seat.number}</p>
          <p>{selected.has(hover.ref.seat.index) ? "Selected" : titleCase(["AVAILABLE", "HELD", "BOOKED", "NOT_FOR_SALE"][statusAt(status.data, hover.ref.seat.index)]!)}
            {hover.ref.seat.type !== "STANDARD" && ` · ${hover.ref.seat.type === "VIP" ? "VIP" : titleCase(hover.ref.seat.type)}`}</p>
          <p>{hoverPrice ? <>{formatMoney(hoverPrice.finalPrice)}{hoverPrice.discountPercent > 0 && <> <s className="opacity-60">{formatMoney(hoverPrice.base)}</s> {hoverPrice.discountPercent}% off</>}</> : "No price yet"}</p>
        </div>
      )}
    </div>
  );
}
