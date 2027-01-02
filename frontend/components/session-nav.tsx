"use client";

import { cn } from "cn";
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
  if (status === "loading") return <span className="h-8 w-16" />;
  if (status === "signed-out") {
    return <Link href={loginUrl(pathname === "/login" ? "/" : safeNext(pathname))} className={cn(buttonVariants({ size: "sm" }), "bg-white text-brand hover:bg-white/85")}>Log in</Link>;
  }
  return (
    <>
      {user?.role === "ADMIN" && <Link href="/admin" data-admin className="text-sm font-medium text-white/85 hover:text-white">Admin</Link>}
      {user && user.role !== "ADMIN" && <span className="hidden text-sm text-white/75 md:inline">{user.name ?? user.phone}</span>}
      <Button variant="ghost" size="sm" className="border-white/40 text-white hover:bg-white/15 hover:text-white" onClick={() => logOut().catch((e: Error) => toast.error(e.message))}>Log out</Button>
    </>
  );
}
