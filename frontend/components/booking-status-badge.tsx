import { Badge } from "@/components/ui/badge";
import type { BookingStatus } from "@/lib/api/types";

const LOOK: Record<BookingStatus, { label: string; variant: "default" | "secondary" | "destructive" | "outline" }> = {
  PENDING_PAYMENT: { label: "Waiting for payment", variant: "secondary" },
  CONFIRMED: { label: "Confirmed", variant: "default" },
  EXPIRED: { label: "Expired", variant: "outline" },
  FAILED: { label: "Failed", variant: "destructive" },
  CANCELLED: { label: "Cancelled", variant: "outline" },
};

export function BookingStatusBadge({ status }: { status: BookingStatus }) {
  return <Badge variant={LOOK[status].variant}>{LOOK[status].label}</Badge>;
}
