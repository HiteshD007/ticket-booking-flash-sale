"use client";

import { cn } from "cn";
import Link from "next/link";
import { usePathname } from "next/navigation";

export function AdminTabs() {
  const onStadiums = usePathname().startsWith("/admin/stadiums");
  return (
    <nav aria-label="Admin" className="flex gap-6">
      {([["Matches", "/admin", !onStadiums], ["Stadiums", "/admin/stadiums", onStadiums]] as const).map(([name, href, active]) => (
        <Link key={href} href={href} aria-current={active ? "page" : undefined}
              className={cn("border-b-4 pb-2 font-display text-2xl font-bold", active ? "border-white" : "border-transparent text-white/70 hover:text-white")}>{name}</Link>
      ))}
    </nav>
  );
}
