import { Badge } from "@/components/ui/badge";
import type { BookingStatus } from "@/lib/api/types";

const LOOK: Record<BookingStatus, { label: string; variant: "default" | "secondary" | "destructive" | "outline"; className?: string }> = {
  PENDING_PAYMENT: { label: "Waiting for payment", variant: "default", className: "bg-seat-held text-brand" },
  CONFIRMED: { label: "Confirmed", variant: "default", className: "bg-seat-available text-white" },
  EXPIRED: { label: "Expired", variant: "secondary" },
  FAILED: { label: "Failed", variant: "destructive" },
  CANCELLED: { label: "Cancelled", variant: "secondary" },
};

export function BookingStatusBadge({ status }: { status: BookingStatus }) {
  const { label, variant, className } = LOOK[status];
  return <Badge variant={variant} className={`h-6 px-2.5 ${className ?? ""}`}>{label}</Badge>;
}
