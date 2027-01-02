"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { adminApi } from "@/lib/api/admin";
import type { AdminWaitingRoom } from "@/lib/api/types";
import { fromIstInput, toIstInput } from "@/lib/format";
import { FormError, Section, TextField } from "./form";
import { useAdminSave } from "./use-admin";

export function WaitingRoomSection({ matchId }: { matchId: string }) {
  const { data, error } = useQuery({ queryKey: ["admin", "waiting-room", matchId], queryFn: () => adminApi.waitingRoom(matchId) });
  return (
    <Section title={`Waiting room: ${data ? (data.enabled ? "on" : "off") : "…"}`}>
      {data ? <RoomForm key={String(data.enabled)} matchId={matchId} room={data} /> : error ? <FormError error={error} /> : <Skeleton className="h-24" />}
    </Section>
  );
}

function RoomForm({ matchId, room }: { matchId: string; room: AdminWaitingRoom }) {
  const [opensAt, setOpensAt] = useState(toIstInput(room.opensAt ?? new Date().toISOString()));
  const [maxActive, setMaxActive] = useState(String(room.maxActive ?? 50));
  const save = useAdminSave(() => adminApi.saveWaitingRoom(matchId, { opensAt: fromIstInput(opensAt), maxActive: Number(maxActive) }), room.enabled ? "Waiting room saved" : "Waiting room is on");
  const remove = useAdminSave(() => adminApi.removeWaitingRoom(matchId), "Waiting room is off");
  return (
    <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined); }}>
      <p>For big sales: people queue, and only a limited number can pick seats at once.</p>
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField label="Opens at (India time)" type="datetime-local" required value={opensAt} onChange={(e) => setOpensAt(e.target.value)} hint="Until then people gather, and get a random place." />
        <TextField label="People picking seats at once" type="number" min={1} max={100_000} required value={maxActive} onChange={(e) => setMaxActive(e.target.value)} />
      </div>
      <FormError error={save.error ?? remove.error} />
      <div className="flex gap-3">
        <Button type="submit" disabled={save.isPending}>{room.enabled ? "Save waiting room" : "Turn on"}</Button>
        {room.enabled && <Button type="button" variant="outline" disabled={remove.isPending} onClick={() => remove.mutate(undefined)}>Turn off</Button>}
      </div>
    </form>
  );
}
