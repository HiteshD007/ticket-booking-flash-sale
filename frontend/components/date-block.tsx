import { formatDayParts } from "@/lib/format";

/** The date as on a fixture list. The full date and time are always written next to it, so it's hidden from screen readers. */
export function DateBlock({ iso }: { iso: string }) {
  const d = formatDayParts(iso);
  return (
    <div aria-hidden="true" className="grid w-16 shrink-0 justify-items-center rounded-lg bg-brand py-2 text-white">
      <span className="text-xs text-white/75">{d.weekday}</span>
      <span className="font-display text-3xl leading-none font-bold tabular-nums">{d.day}</span>
      <span className="text-sm font-medium">{d.month}</span>
    </div>
  );
}
