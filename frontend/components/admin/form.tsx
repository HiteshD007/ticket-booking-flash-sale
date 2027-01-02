"use client";

import { AlertDialog } from "@base-ui/react/alert-dialog";
import { cn } from "cn";
import { useId } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";

const CONTROL = "h-10 bg-card md:text-base";

interface FieldProps { label: string; hint?: string; className?: string }

/** Label, input and hint, connected for screen readers. */
export function TextField({ label, hint, className, id: ownId, ...input }: FieldProps & React.ComponentProps<"input">) {
  const newId = useId();
  const id = ownId ?? newId;
  return (
    <div className={cn("space-y-1.5", className)}>
      <Label htmlFor={id}>{label}</Label>
      <Input id={id} aria-describedby={hint ? `${id}-hint` : undefined} className={CONTROL} {...input} />
      {hint && <p id={`${id}-hint`} className="text-sm text-muted-foreground">{hint}</p>}
    </div>
  );
}

/** The browser's own select: on phones it opens the system picker. */
export function SelectField({ label, hint, className, children, ...select }: FieldProps & React.ComponentProps<"select">) {
  const id = useId();
  return (
    <div className={cn("space-y-1.5", className)}>
      <Label htmlFor={id}>{label}</Label>
      <select id={id} aria-describedby={hint ? `${id}-hint` : undefined} className={cn(CONTROL, "w-full rounded-lg border border-input px-2 text-base outline-none focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 disabled:opacity-50")} {...select}>{children}</select>
      {hint && <p id={`${id}-hint`} className="text-sm text-muted-foreground">{hint}</p>}
    </div>
  );
}

/** Checkbox or radio with its text. */
export function Choice({ children, className, ...input }: React.ComponentProps<"input">) {
  return (
    <label className={cn("flex min-h-8 cursor-pointer items-center gap-2 has-disabled:cursor-default has-disabled:opacity-60", className)}>
      <input {...input} className="size-4 shrink-0 accent-brand" />{children}
    </label>
  );
}

export function FormError({ error }: { error: Error | null }) {
  return error && <p role="alert" className="rounded-lg bg-destructive/10 px-3 py-2 text-destructive">{error.message}</p>;
}

export function Section({ title, action, children }: { title: string; action?: React.ReactNode; children: React.ReactNode }) {
  return (
    <section className="rounded-xl border bg-card p-4 sm:p-6">
      <div className="mb-4 flex min-h-10 flex-wrap items-center justify-between gap-3">
        <h2 className="font-display text-2xl font-bold">{title}</h2>{action}
      </div>
      {children}
    </section>
  );
}

/** For what can't be undone. It stays open with the error if the server refuses. */
export function ConfirmButton({ trigger, title, text, confirm, onConfirm, pending, error, size = "default" }: {
  trigger: string; title: string; text: string; confirm: string; onConfirm: () => void; pending: boolean; error: Error | null; size?: "default" | "sm";
}) {
  return (
    <AlertDialog.Root>
      <AlertDialog.Trigger render={<Button variant="destructive" size={size} />}>{trigger}</AlertDialog.Trigger>
      <AlertDialog.Portal>
        <AlertDialog.Backdrop className="fixed inset-0 z-40 bg-brand/60" />
        <AlertDialog.Popup className="fixed top-1/2 left-1/2 z-50 w-[calc(100%-2rem)] max-w-md -translate-x-1/2 -translate-y-1/2 space-y-4 rounded-2xl bg-card p-6 outline-none">
          <AlertDialog.Title className="font-display text-2xl leading-tight font-bold">{title}</AlertDialog.Title>
          <AlertDialog.Description>{text}</AlertDialog.Description>
          <FormError error={error} />
          <div className="flex flex-wrap justify-end gap-3">
            <AlertDialog.Close render={<Button variant="outline" />}>Keep it</AlertDialog.Close>
            <Button className="bg-destructive text-white hover:bg-destructive/85" disabled={pending} onClick={onConfirm}>{confirm}</Button>
          </div>
        </AlertDialog.Popup>
      </AlertDialog.Portal>
    </AlertDialog.Root>
  );
}
