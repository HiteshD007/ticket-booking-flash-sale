import type { Metadata } from "next";
import { RequireSession } from "@/components/require-session";
import { BookingList } from "./booking-list";

export const metadata: Metadata = { title: "My bookings" };

export default function BookingsPage() {
  return (
    <div className="wrap max-w-4xl py-8 sm:py-12">
      <h1 className="font-display text-5xl font-bold">My bookings</h1>
      <RequireSession><BookingList /></RequireSession>
    </div>
  );
}
