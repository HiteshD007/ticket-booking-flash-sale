import type { Metadata } from "next";
import { connection } from "next/server";
import { api } from "@/lib/api/client";
import { MatchBrowser } from "./match-browser";

export const metadata: Metadata = { title: "All matches" };

export default async function MatchesPage() {
  await connection(); // not at build time: there's no backend to ask then
  return (
    <div className="wrap py-8 sm:py-12">
      <h1 className="font-display text-5xl font-bold">All matches</h1>
      <MatchBrowser matches={await api.upcomingMatches()} />
    </div>
  );
}
