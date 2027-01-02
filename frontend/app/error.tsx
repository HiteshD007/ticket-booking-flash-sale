"use client";

import { Button } from "@/components/ui/button";

export default function ErrorPage({ reset }: { error: Error; reset: () => void }) {
  return (
    <div className="wrap py-24 text-center">
      <h1 className="font-display text-5xl font-bold">This page couldn&apos;t load</h1>
      <p className="mt-2 text-muted-foreground">The ticket service may be down for a moment.</p>
      <Button className="mt-4" onClick={reset}>Try again</Button>
    </div>
  );
}
