"use client";

import { useMutation, useQuery } from "@tanstack/react-query";
import { cn } from "cn";
import Link from "next/link";
import { toast } from "sonner";
import { BookingStatusBadge } from "@/components/booking-status-badge";
import { MatchName, useMatch } from "@/components/match-name";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button, buttonVariants } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { ApiError, api } from "@/lib/api/client";
import { formatCountdown, formatDateTime, formatMoney } from "@/lib/format";
import { paymentState } from "@/lib/payment-state";
import { useMillisLeft } from "@/lib/use-millis-left";

/** `returned`: the gateway sent the browser back here. That proves nothing; it only means "look for a result". */
export function BookingView({ id, returned }: { id: string; returned: boolean }) {
  const { data: booking, error, refetch } = useQuery({
    queryKey: ["booking", id],
    queryFn: () => api.booking(id),
    // While waiting, the status can change without us: a payment arrives, or the hold expires.
    refetchInterval: (q) => (q.state.data?.status === "PENDING_PAYMENT" ? (returned ? 1000 : 5000) : false),
  });
  // Another service, so it can fail on its own: then the page still works, just without the details.
  const { data: payments = [] } = useQuery({
    queryKey: ["payments", id, booking?.status], // a new booking status means there may be news here too
    queryFn: () => api.payments(id),
    enabled: !!booking,
    placeholderData: (old) => old,
    refetchInterval: (q) => (booking && paymentState(booking, q.state.data ?? [], returned).unsettled ? 1500 : false),
  });
  const millisLeft = useMillisLeft();
  const match = useMatch(booking?.matchId);

  const pay = useMutation({
    mutationFn: () => api.startPayment(id),
    onSuccess: (link) => window.location.assign(link.checkoutUrl),
    onError: (e) => {
      toast.error(e.message);
      refetch(); // e.g. 409 because it was paid in another tab
    },
  });
  const cancel = useMutation({
    mutationFn: () => api.releaseBooking(id),
    onSuccess: () => toast.success("Your seats were released."),
    onError: (e) => toast.error(e.message),
    onSettled: () => refetch(), // e.g. 409 because it was confirmed in another tab
  });

  if (error && !booking) {
    const missing = error instanceof ApiError && (error.status === 404 || error.status === 400);
    return (
      <Alert>
        <AlertTitle>{missing ? "Booking not found" : "Couldn't load your booking"}</AlertTitle>
        <AlertDescription>
          {missing ? "Check the link, or look in My bookings." : error.message}
          {!missing && <Button variant="outline" size="sm" className="mt-2" onClick={() => refetch()}>Try again</Button>}
        </AlertDescription>
      </Alert>
    );
  }
  if (!booking) return <Skeleton className="h-96" />;

  const pending = booking.status === "PENDING_PAYMENT";
  const canPay = millisLeft(booking.payBy) > 0;
  const timeUp = pending && millisLeft(booking.expiresAt) <= 0; // the row is marked EXPIRED up to ~15 s later
  const busy = pay.isPending || cancel.isPending;
  const { progress, refund } = paymentState(booking, payments, returned);

  return (
    <article className="overflow-hidden rounded-2xl border bg-card">
      <header className="bg-brand px-5 py-6 text-white sm:px-8">
        <BookingStatusBadge status={timeUp ? "EXPIRED" : booking.status} />
        <h1 className="mt-3 font-display text-4xl leading-none font-bold text-balance sm:text-5xl"><MatchName matchId={booking.matchId} /></h1>
        <p className="mt-3 min-h-6 text-white/85">{match && `${formatDateTime(match.startsAt)} · ${match.stadium.name}`}</p>
      </header>
      <div className="space-y-5 px-5 py-6 sm:px-8">
        {progress === "confirming" && (
          <Alert><AlertTitle>Payment received</AlertTitle><AlertDescription>Confirming your seats…</AlertDescription></Alert>
        )}
        {progress === "checking" && !timeUp && (
          <Alert>
            <AlertTitle>Checking your payment…</AlertTitle>
            <AlertDescription>This can take a minute. You won&apos;t be charged twice.{canPay && " If you didn't finish paying, you can continue below."}</AlertDescription>
          </Alert>
        )}
        {progress === "declined" && !timeUp && (
          <Alert variant="destructive">
            <AlertTitle>The payment didn&apos;t go through</AlertTitle>
            <AlertDescription>{canPay ? "Your seats are still held. You can try again." : "There's no time left for another try."}</AlertDescription>
          </Alert>
        )}
        {refund !== "none" && (
          <Alert>
            <AlertTitle>{refund === "done" ? "Payment refunded" : "Your refund is on its way"}</AlertTitle>
            <AlertDescription>
              {booking.status === "CONFIRMED" ? "This booking was paid twice. The extra payment goes back to you."
                : booking.status === "CANCELLED" ? "The match was cancelled. You get back everything you paid."
                : "Your payment came too late to keep the seats, so the money goes back to you."}
            </AlertDescription>
          </Alert>
        )}
        {pending && !timeUp && progress !== "confirming" && (
          canPay
            ? <PayTimer left={millisLeft(booking.payBy)} total={new Date(booking.payBy).getTime() - new Date(booking.createdAt).getTime()} />
            : <p>It&apos;s too late to start a payment. Your seats are released in <strong className="tabular-nums">{formatCountdown(millisLeft(booking.expiresAt))}</strong>.</p>
        )}
        {(timeUp || booking.status === "EXPIRED") && <p>This booking has ended and the seats were released.</p>}
        {booking.status === "CANCELLED" && <p className="text-lg"><strong className="font-display text-3xl font-bold">This match was cancelled</strong><br />These tickets are no longer valid.</p>}
        {booking.status === "FAILED" && <p>We couldn&apos;t secure these seats.</p>}
        {booking.status === "CONFIRMED" && <p className="text-lg"><strong className="font-display text-3xl font-bold">You&apos;re going!</strong><br />Your seats are booked.</p>}
        <ul className="divide-y border-t">
          {booking.seats.map((s) => (
            <li key={s.seatIndex} className="flex flex-wrap items-end justify-between gap-x-6 gap-y-2 py-4">
              <dl className="flex gap-5 sm:gap-8">
                {[["Stand", s.standName], ["Block", s.blockCode], ["Row", s.rowLabel], ["Seat", s.seatNumber]].map(([name, value]) => (
                  <div key={name}><dt className="text-sm text-muted-foreground">{name}</dt><dd className="font-display text-2xl leading-tight font-bold sm:text-3xl">{value}</dd></div>
                ))}
              </dl>
              <span className="text-lg font-medium tabular-nums">{formatMoney(s.price)}</span>
            </li>
          ))}
        </ul>
      </div>
      {/* The tear-off line: two notches in the page colour over a dashed rule. */}
      <div className="relative border-t-2 border-dashed border-input before:absolute before:-top-3 before:-left-3 before:size-6 before:rounded-full before:border before:border-border before:bg-background after:absolute after:-top-3 after:-right-3 after:size-6 after:rounded-full after:border after:border-border after:bg-background" />
      <footer className="flex flex-wrap items-center justify-between gap-x-8 gap-y-4 px-5 py-6 sm:px-8">
        <p><span className="text-sm text-muted-foreground">Total</span><br /><span className="font-display text-4xl leading-none font-bold tabular-nums">{formatMoney(booking.totalAmount)}</span></p>
        <div className="flex flex-wrap gap-3">
        {progress === "confirming" ? null : pending && !timeUp ? (
          <>
            <Button size="lg" disabled={busy || !canPay} onClick={() => pay.mutate()}>{pay.isPending ? "Opening…" : progress === "checking" ? "Continue paying" : `Pay ${formatMoney(booking.totalAmount)}`}</Button>
            <Button size="lg" variant="outline" disabled={busy} onClick={() => cancel.mutate()}>Release seats</Button>
          </>
        ) : booking.status === "CONFIRMED" ? (
          <Link href="/bookings" className={cn(buttonVariants({ size: "lg", variant: "outline" }))}>My bookings</Link>
        ) : booking.status === "CANCELLED" ? (
          <Link href="/matches" className={buttonVariants({ size: "lg" })}>Find another match</Link>
        ) : (
          <Link href={`/match/${booking.matchId}`} className={buttonVariants({ size: "lg" })}>Choose seats again</Link>
        )}
        </div>
      </footer>
    </article>
  );
}

function PayTimer({ left, total }: { left: number; total: number }) {
  return (
    <div>
      <div className="flex flex-wrap items-end justify-between gap-x-6">
        <p className="text-lg">Pay in time to keep your seats.</p>
        <p><strong className="font-display text-6xl leading-none font-bold text-sale tabular-nums" data-testid="countdown">{formatCountdown(left)}</strong> left</p>
      </div>
      <div className="mt-3 h-2 overflow-hidden rounded-full bg-muted"><div className="h-full rounded-full bg-sale" style={{ width: `${Math.min(100, Math.max(0, (left / total) * 100))}%` }} /></div>
    </div>
  );
}
