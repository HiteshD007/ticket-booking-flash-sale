import type { Metadata } from "next";
import { Barlow, Barlow_Condensed } from "next/font/google";
import Link from "next/link";
import { SessionNav } from "@/components/session-nav";
import "./globals.css";
import { Providers } from "./providers";

// Downloaded at build time and served by us, so visitors make no request to Google. latin-ext has the ₹ sign.
const barlow = Barlow({ subsets: ["latin", "latin-ext"], weight: ["400", "500", "600"], variable: "--font-barlow" });
const condensed = Barlow_Condensed({ subsets: ["latin", "latin-ext"], weight: ["600", "700"], variable: "--font-barlow-condensed" });

export const metadata: Metadata = {
  title: { default: "Cricket tickets", template: "%s · Cricket tickets" },
  description: "Pick your seats for upcoming cricket matches",
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en" className={`${barlow.variable} ${condensed.variable}`}>
      <body className="flex min-h-screen flex-col antialiased">
        <Providers>
          <header className="bg-brand text-white">
            <nav className="group/nav wrap flex h-16 items-center gap-3 sm:gap-5">
              <Link href="/" className="mr-auto flex items-center gap-2 font-display text-xl font-bold whitespace-nowrap sm:text-2xl">
                <svg viewBox="0 0 24 24" className="size-7" aria-hidden="true">
                  <circle cx="12" cy="12" r="11" className="fill-sale" />
                  <path d="M8 2.2c3.6 6 3.6 13.6 0 19.6M16 2.2c-3.6 6-3.6 13.6 0 19.6" fill="none" stroke="#fff" strokeWidth="1.5" strokeDasharray="2 1.6" />
                </svg>
                {/* An admin has one link more, which doesn't fit next to the name on a phone. */}
                <span className="group-has-[[data-admin]]/nav:max-sm:sr-only">Cricket tickets</span>
              </Link>
              <Link href="/matches" className="text-sm font-medium text-white/85 hover:text-white max-sm:hidden">Matches</Link>
              <Link href="/bookings" className="text-sm font-medium whitespace-nowrap text-white/85 hover:text-white">My bookings</Link>
              <SessionNav />
            </nav>
          </header>
          <main className="flex-1">{children}</main>
          <footer className="mt-16 border-t">
            <p className="wrap py-6 text-sm text-muted-foreground">A learning project. Payments go to a test gateway, so no real money is charged.</p>
          </footer>
        </Providers>
      </body>
    </html>
  );
}
