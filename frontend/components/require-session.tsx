"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { buttonVariants } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useSession } from "@/lib/api/use-session";
import { loginUrl } from "@/lib/login-redirect";

/** Only for a friendly page. The real protection is on the server: without a token it returns no data. */
export function RequireSession({ children, text = "Log in to see your bookings." }: { children: React.ReactNode; text?: string }) {
  const { status } = useSession();
  const pathname = usePathname();
  if (status === "loading") return <Skeleton className="mt-6 h-40" />;
  if (status === "signed-in") return children;
  return (
    <div className="mt-6 space-y-4 rounded-xl border bg-card p-6">
      <p className="text-lg">{text}</p>
      <Link href={loginUrl(pathname)} className={buttonVariants()}>Log in</Link>
    </div>
  );
}
