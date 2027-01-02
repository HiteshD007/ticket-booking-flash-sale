"use client";

import { useMutation } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import { GroundArt } from "@/components/ground-art";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { logIn, requestOtp } from "@/lib/api/session";
import { useSession } from "@/lib/api/use-session";

export function LoginForm({ next }: { next: string }) {
  const router = useRouter();
  const { status } = useSession();
  const [phone, setPhone] = useState("");
  const [code, setCode] = useState("");
  const [sent, setSent] = useState(false);
  const [wait, setWait] = useState(0); // seconds until "Send again" works

  const send = useMutation({ mutationFn: () => requestOtp(phone), onSuccess: (r) => { setSent(true); setCode(""); setWait(r.resendAfterSeconds); } });
  const verify = useMutation({ mutationFn: () => logIn(phone, code) });

  useEffect(() => { if (status === "signed-in") router.replace(next); }, [status, next, router]);
  useEffect(() => {
    if (wait <= 0) return;
    const t = setTimeout(() => setWait(wait - 1), 1000);
    return () => clearTimeout(t);
  }, [wait]);

  const step = sent ? verify : send;
  const busy = send.isPending || verify.isPending || verify.isSuccess;
  const error = verify.error ?? send.error;

  return (
    <section className="relative isolate overflow-hidden bg-brand min-h-[calc(100svh-4rem)] px-4 py-10 sm:py-24">
    <GroundArt className="absolute inset-x-0 bottom-0 -z-10 h-full w-full" />
    <Card className="mx-auto max-w-md py-6 shadow-2xl [--card-spacing:--spacing(6)]">
      <CardHeader>
        <CardTitle className="text-4xl leading-tight font-bold"><h1>{sent ? "Enter the code" : "Log in or sign up"}</h1></CardTitle>
        <CardDescription className="text-base">{sent ? `We sent a 6-digit code to ${phone}.` : "We'll send a code to your phone. No password needed."}</CardDescription>
      </CardHeader>
      <CardContent>
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); send.reset(); verify.reset(); step.mutate(); }}>
          {sent ? (
            <div className="space-y-2">
              <Label htmlFor="code">Code</Label>
              <Input id="code" key="code" className="h-14 text-center font-display text-3xl tracking-[0.3em] md:text-3xl" value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, "").slice(0, 6))}
                     inputMode="numeric" autoComplete="one-time-code" autoFocus required minLength={6} aria-invalid={!!error} aria-describedby="login-error" />
            </div>
          ) : (
            <div className="space-y-2">
              <Label htmlFor="phone">Phone number</Label>
              <Input id="phone" key="phone" className="h-12 text-lg md:text-lg" type="tel" value={phone} onChange={(e) => setPhone(e.target.value)} placeholder="+91 98765 43210"
                     autoComplete="tel" autoFocus required aria-invalid={!!error} aria-describedby="login-error" />
            </div>
          )}
          <p id="login-error" role="alert" className="text-sm text-destructive empty:hidden">{error?.message}</p>
          <Button type="submit" size="lg" className="w-full" disabled={busy}>{sent ? "Log in" : "Send code"}</Button>
          {sent && (
            <div className="flex justify-between">
              <Button type="button" variant="ghost" size="sm" disabled={busy} onClick={() => { setSent(false); verify.reset(); }}>Change number</Button>
              <Button type="button" variant="ghost" size="sm" disabled={busy || wait > 0} onClick={() => { verify.reset(); send.mutate(); }}>
                {wait > 0 ? `Send again in ${wait}s` : "Send again"}
              </Button>
            </div>
          )}
        </form>
      </CardContent>
    </Card>
    </section>
  );
}
