/** Only paths on this site. Otherwise /login?next=https://evil.example sends people to a fake page right after logging in. */
export function safeNext(next: unknown): string {
  if (typeof next !== "string" || !next.startsWith("/")) return "/";
  try {
    const url = new URL(next, "http://here"); // the browser's own rules: also catches "//evil" and "/\\evil"
    return url.origin === "http://here" ? url.pathname + url.search : "/";
  } catch {
    return "/";
  }
}
export const loginUrl = (next: string) => `/login?next=${encodeURIComponent(next)}`;

/** The selection survives the trip to the login page. sessionStorage: this tab only, gone when it closes. */
const key = (matchId: string) => `seats:${matchId}`;
export const keepSeats = (matchId: string, seats: number[]) => sessionStorage.setItem(key(matchId), JSON.stringify(seats));
export function takeKeptSeats(matchId: string): number[] {
  const kept = sessionStorage.getItem(key(matchId));
  sessionStorage.removeItem(key(matchId));
  return kept ? JSON.parse(kept) : [];
}
