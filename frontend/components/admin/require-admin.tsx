"use client";

import { cn } from "cn";
import Link from "next/link";
import { RequireSession } from "@/components/require-session";
import { buttonVariants } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useSession } from "@/lib/api/use-session";

/** Only for a friendly page. The server refuses every admin request without the role. */
export function RequireAdmin({ children }: { children: React.ReactNode }) {
  return <RequireSession text="Log in as an admin to manage matches."><AdminOnly>{children}</AdminOnly></RequireSession>;
}

function AdminOnly({ children }: { children: React.ReactNode }) {
  const { user } = useSession();
  if (!user) return <Skeleton className="h-60" />; // signed in, but the server hasn't told us who yet
  if (user.role === "ADMIN") return children;
  return (
    <div className="space-y-4">
      <p className="text-lg">This area is for admins. You&apos;re logged in as {user.phone}.</p>
      <Link href="/matches" className={cn(buttonVariants({ variant: "outline" }))}>See all matches</Link>
    </div>
  );
}
