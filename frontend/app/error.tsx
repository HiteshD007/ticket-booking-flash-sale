"use client";

import { Button } from "@/components/ui/button";

export default function ErrorPage({ reset }: { error: Error; reset: () => void }) {
  return (
    <div className="py-16 text-center">
      <h1 className="text-xl font-semibold">This page couldn&apos;t load</h1>
      <p className="mt-2 text-muted-foreground">The ticket service may be down for a moment.</p>
      <Button className="mt-4" onClick={reset}>Try again</Button>
    </div>
  );
}
