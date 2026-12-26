"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { toast } from "sonner";
import { Button, buttonVariants } from "@/components/ui/button";
import { logOut } from "@/lib/api/session";
import { useSession } from "@/lib/api/use-session";
import { loginUrl, safeNext } from "@/lib/login-redirect";

export function SessionNav() {
  const { status, user } = useSession();
  const pathname = usePathname();
  if (status === "loading") return <span className="h-7" />;
  if (status === "signed-out") {
    return <Link href={loginUrl(pathname === "/login" ? "/" : safeNext(pathname))} className={buttonVariants({ size: "sm" })}>Log in</Link>;
  }
  return (
    <>
      {user && <span className="hidden text-sm text-muted-foreground sm:inline">{user.name ?? user.phone}</span>}
      <Button variant="outline" size="sm" onClick={() => logOut().catch((e: Error) => toast.error(e.message))}>Log out</Button>
    </>
  );
}
