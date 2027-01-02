"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { Button, buttonVariants } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { adminApi } from "@/lib/api/admin";
import { api } from "@/lib/api/client";
import { fromIstInput, toIstInput } from "@/lib/format";
import { FormError, Section, SelectField, TextField } from "./form";
import { PriceFields, type Prices, toPriceInput } from "./price-fields";
import { useAdminSave, useStadiums } from "./use-admin";

export function NewMatchForm() {
  const router = useRouter();
  const stadiums = useStadiums();
  const usable = stadiums.data?.filter((s) => s.totalCapacity > 0) ?? [];
  const [chosen, setChosen] = useState("");
  const stadium = usable.find((s) => s.id === chosen) ?? usable[0];
  const layout = useQuery({
    queryKey: ["layout", stadium?.id, stadium?.layoutVersion], queryFn: () => api.layout(stadium!.id, stadium!.layoutVersion), enabled: !!stadium,
  });
  const [match, setMatch] = useState({ homeTeam: "", awayTeam: "", startsAt: "" });
  const [prices, setPrices] = useState<Prices>({});
  const set = (field: keyof typeof match) => (e: React.ChangeEvent<HTMLInputElement>) => setMatch({ ...match, [field]: e.target.value });

  const create = useAdminSave(
    () => adminApi.createMatch({ ...match, startsAt: fromIstInput(match.startsAt), stadiumId: stadium!.id, prices: toPriceInput(layout.data!, prices) }),
    "Match created", (m) => router.push(`/admin/matches/${m.id}`));

  if (stadiums.error && !stadiums.data) return <FormError error={stadiums.error} />;
  if (!stadiums.data) return <Skeleton className="h-96" />;
  if (!stadium) {
    return (
      <div className="space-y-4">
        <p className="text-lg">A match needs a stadium with seats.</p>
        <Link href="/admin/stadiums/new" className={buttonVariants()}>New stadium</Link>
      </div>
    );
  }
  return (
    <form className="space-y-5" onSubmit={(e) => { e.preventDefault(); create.mutate(undefined); }}>
      <h1 className="font-display text-4xl font-bold">New match</h1>
      <Section title="Match">
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField label="Home team" required maxLength={100} value={match.homeTeam} onChange={set("homeTeam")} />
          <TextField label="Away team" required maxLength={100} value={match.awayTeam} onChange={set("awayTeam")} />
          <SelectField label="Stadium" value={stadium.id} onChange={(e) => { setChosen(e.target.value); setPrices({}); }}>
            {usable.map((s) => <option key={s.id} value={s.id}>{s.name} ({s.totalCapacity.toLocaleString("en-IN")} seats)</option>)}
          </SelectField>
          <TextField label="Starts at (India time)" type="datetime-local" required min={toIstInput(new Date().toISOString())} value={match.startsAt} onChange={set("startsAt")}
                     hint="Other stadiums can have a match at the same time." />
        </div>
      </Section>
      <Section title="Prices">
        {layout.data ? <PriceFields layout={layout.data} value={prices} onChange={setPrices} /> : layout.error ? <FormError error={layout.error} /> : <Skeleton className="h-20" />}
      </Section>
      <FormError error={create.error} />
      <Button type="submit" size="lg" disabled={create.isPending || !layout.data}>{create.isPending ? "Creating…" : "Create match"}</Button>
    </form>
  );
}
