import type { Metadata } from "next";
import { RequireSession } from "@/components/require-session";
import { BookingView } from "./booking-view";

export const metadata: Metadata = { title: "Your booking" };

type Props = { params: Promise<{ id: string }>; searchParams: Promise<{ returned?: string }> };

export default async function BookingPage({ params, searchParams }: Props) {
  return <RequireSession><BookingView id={(await params).id} returned={(await searchParams).returned === "1"} /></RequireSession>;
}
