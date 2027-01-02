// Fixed locale and time zone: matches are in India, and the server and the browser must print the same text
// (otherwise React reports a hydration mismatch).
const rupees = new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR", maximumFractionDigits: 2, minimumFractionDigits: 0 });
const dateTime = new Intl.DateTimeFormat("en-IN", {
  weekday: "short", day: "numeric", month: "short", year: "numeric", hour: "numeric", minute: "2-digit", timeZone: "Asia/Kolkata",
});

export const formatMoney = (n: number) => rupees.format(n);
export const formatDateTime = (iso: string) => `${dateTime.format(new Date(iso))} IST`;

export function formatCountdown(ms: number): string {
  const s = Math.max(0, Math.ceil(ms / 1000));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
}

export const titleCase = (s: string) => s.toLowerCase().replace(/_/g, " ").replace(/^./, (c) => c.toUpperCase());

const dayParts = new Intl.DateTimeFormat("en-IN", { weekday: "short", day: "numeric", month: "short", timeZone: "Asia/Kolkata" });

/** For the date block on fixtures and tickets. */
export function formatDayParts(iso: string) {
  const part = Object.fromEntries(dayParts.formatToParts(new Date(iso)).map((p) => [p.type, p.value]));
  return { weekday: part.weekday ?? "", day: part.day ?? "", month: part.month ?? "" };
}

/** For waits of hours or days, where m:ss would be unreadable. Never negative. */
export function splitDuration(ms: number) {
  const s = Math.max(0, Math.ceil(ms / 1000));
  return { days: Math.floor(s / 86_400), hours: Math.floor(s / 3600) % 24, minutes: Math.floor(s / 60) % 60, seconds: s % 60 };
}
