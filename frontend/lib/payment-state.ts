import type { Booking, Payment } from "./api/types";

/** What to tell the user about their payments. `payments` is newest first; `returned` = just back from the pay page. */
export function paymentState(booking: Booking, payments: Payment[], returned: boolean) {
  const latest = payments[0]?.status;
  const has = (s: Payment["status"]) => payments.some((p) => p.status === s);
  const pending = booking.status === "PENDING_PAYMENT";
  const over = booking.status === "EXPIRED" || booking.status === "FAILED";

  const progress = !pending ? "none" as const
    : has("CAPTURED") ? "confirming" as const // paid; main-service is a moment behind
    : latest === "FAILED" ? "declined" as const
    : latest === "CREATED" && returned ? "checking" as const // paid but no webhook yet, or left without paying: we can't tell
    : "none" as const;

  // Paid, but the booking is over: the refund is certain even before payment-service has heard about it.
  const refund = has("REFUND_PENDING") || (over && has("CAPTURED")) ? "pending" as const : has("REFUNDED") ? "done" as const : "none" as const;

  // Something can still change by itself, so keep asking.
  const unsettled = progress === "confirming" || progress === "checking" || refund === "pending" || (over && latest === "CREATED" && returned);
  return { progress, refund, unsettled };
}
