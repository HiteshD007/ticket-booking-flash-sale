import type { Metadata } from "next";
import { RequireSession } from "@/components/require-session";
import { BookingList } from "./booking-list";

export const metadata: Metadata = { title: "My bookings" };

export default function BookingsPage() {
  return (
    <>
      <h1 className="text-2xl font-semibold tracking-tight">My bookings</h1>
      <RequireSession><BookingList /></RequireSession>
    </>
  );
}
