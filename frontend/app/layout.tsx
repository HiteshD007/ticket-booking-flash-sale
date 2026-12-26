import type { Metadata } from "next";
import Link from "next/link";
import { SessionNav } from "@/components/session-nav";
import "./globals.css";
import { Providers } from "./providers";

export const metadata: Metadata = {
  title: { default: "Cricket tickets", template: "%s · Cricket tickets" },
  description: "Pick your seats for upcoming cricket matches",
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en">
      <body className="min-h-screen antialiased">
        <Providers>
          <header className="border-b">
            <nav className="mx-auto flex max-w-6xl items-center gap-4 px-4 py-3">
              <Link href="/" className="mr-auto font-semibold">Cricket tickets</Link>
              <Link href="/bookings" className="text-sm text-muted-foreground hover:text-foreground">My bookings</Link>
              <SessionNav />
            </nav>
          </header>
          <main className="mx-auto max-w-6xl px-4 py-8">{children}</main>
        </Providers>
      </body>
    </html>
  );
}
