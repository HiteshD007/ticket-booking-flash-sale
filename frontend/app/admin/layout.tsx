import type { Metadata } from "next";
import { AdminTabs } from "@/components/admin/admin-tabs";
import { RequireAdmin } from "@/components/admin/require-admin";

export const metadata: Metadata = { title: "Admin", robots: { index: false } };

export default function AdminLayout({ children }: { children: React.ReactNode }) {
  return (
    <>
      <div className="bg-brand pt-4 text-white"><div className="wrap"><AdminTabs /></div></div>
      <div className="wrap py-8"><RequireAdmin>{children}</RequireAdmin></div>
    </>
  );
}
