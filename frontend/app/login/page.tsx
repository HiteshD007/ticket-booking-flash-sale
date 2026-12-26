import type { Metadata } from "next";
import { safeNext } from "@/lib/login-redirect";
import { LoginForm } from "./login-form";

export const metadata: Metadata = { title: "Log in" };

export default async function LoginPage({ searchParams }: { searchParams: Promise<{ next?: string | string[] }> }) {
  return <LoginForm next={safeNext((await searchParams).next)} />;
}
