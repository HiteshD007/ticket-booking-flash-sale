import Link from "next/link";
import { buttonVariants } from "@/components/ui/button";

export default function NotFound() {
  return (
    <div className="wrap py-24 text-center">
      <h1 className="font-display text-5xl font-bold">Page not found</h1>
      <Link href="/" className={buttonVariants({ className: "mt-4" })}>See upcoming matches</Link>
    </div>
  );
}
