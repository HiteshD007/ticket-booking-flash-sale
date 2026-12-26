import Link from "next/link";
import { buttonVariants } from "@/components/ui/button";

export default function NotFound() {
  return (
    <div className="py-16 text-center">
      <h1 className="text-xl font-semibold">Page not found</h1>
      <Link href="/" className={buttonVariants({ className: "mt-4" })}>See upcoming matches</Link>
    </div>
  );
}
