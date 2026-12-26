"use client";

import { useMutation, useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { toast } from "sonner";
import { BookingStatusBadge } from "@/components/booking-status-badge";
import { MatchName } from "@/components/match-name";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button, buttonVariants } from "@/components/ui/button";
import { Card, CardContent, CardFooter, CardHeader, CardTitle } from "@/components/ui/card";
import { Separator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import { ApiError, api } from "@/lib/api/client";
import { formatCountdown, formatMoney } from "@/lib/format";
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
  if (!booking) return <Skeleton className="mx-auto h-80 max-w-lg" />;

  const pending = booking.status === "PENDING_PAYMENT";
  const canPay = millisLeft(booking.payBy) > 0;
  const timeUp = pending && millisLeft(booking.expiresAt) <= 0; // the row is marked EXPIRED up to ~15 s later
  const busy = pay.isPending || cancel.isPending;
  const { progress, refund } = paymentState(booking, payments, returned);

  return (
    <Card className="mx-auto max-w-lg">
      <CardHeader>
        <CardTitle className="flex items-center justify-between gap-2">
          <MatchName matchId={booking.matchId} />
          <BookingStatusBadge status={timeUp ? "EXPIRED" : booking.status} />
        </CardTitle>
      </CardHeader>
      <CardContent className="space-y-4">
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
                : "Your payment came too late to keep the seats, so the money goes back to you."}
            </AlertDescription>
          </Alert>
        )}
        {pending && !timeUp && progress !== "confirming" && (
          canPay
            ? <p>Pay within <strong className="tabular-nums" data-testid="countdown">{formatCountdown(millisLeft(booking.payBy))}</strong> to keep your seats.</p>
            : <p>It&apos;s too late to start a payment. Your seats are released in <strong className="tabular-nums">{formatCountdown(millisLeft(booking.expiresAt))}</strong>.</p>
        )}
        {(timeUp || booking.status === "EXPIRED") && <p>This booking has ended and the seats were released.</p>}
        {booking.status === "FAILED" && <p>We couldn&apos;t secure these seats.</p>}
        {booking.status === "CONFIRMED" && <p>You&apos;re going! Your seats are booked.</p>}
        <ul className="space-y-1 text-sm">
          {booking.seats.map((s) => (
            <li key={s.seatIndex} className="flex justify-between">
              <span>{s.standName} · Block {s.blockCode} · Row {s.rowLabel} · Seat {s.seatNumber}</span>
              <span className="tabular-nums">{formatMoney(s.price)}</span>
            </li>
          ))}
        </ul>
        <Separator />
        <p className="flex justify-between font-medium"><span>Total</span><span className="tabular-nums">{formatMoney(booking.totalAmount)}</span></p>
      </CardContent>
      <CardFooter className="gap-2">
        {progress === "confirming" ? null : pending && !timeUp ? (
          <>
            <Button disabled={busy || !canPay} onClick={() => pay.mutate()}>{pay.isPending ? "Opening…" : progress === "checking" ? "Continue paying" : `Pay ${formatMoney(booking.totalAmount)}`}</Button>
            <Button variant="outline" disabled={busy} onClick={() => cancel.mutate()}>Release seats</Button>
          </>
        ) : booking.status === "CONFIRMED" ? (
          <Link href="/bookings" className={buttonVariants({ variant: "outline" })}>My bookings</Link>
        ) : (
          <Link href={`/match/${booking.matchId}`} className={buttonVariants()}>Choose seats again</Link>
        )}
      </CardFooter>
    </Card>
  );
}
