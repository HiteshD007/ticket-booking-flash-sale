import { ApiError, send } from "./http";
import { accessToken, dropAccessToken } from "./session";
import type { Booking, Layout, MatchDetail, MatchListItem, MatchPrices, Page, Payment, PaymentLink, TopMatch, WaitingRoomPlace } from "./types";

export { ApiError };

/** For the user's own data: adds the access token. A 401 means the server did nothing, so one retry with a new token is safe. */
export async function sendAsUser(path: string, init: RequestInit = {}): Promise<Response> {
  const attempt = async () => send(path, { ...init, headers: { ...init.headers, Authorization: `Bearer ${await accessToken()}` } });
  try {
    return await attempt();
  } catch (e) {
    if (!(e instanceof ApiError && e.status === 401)) throw e;
    dropAccessToken();
    return attempt();
  }
}

const json = async <T>(path: string, init?: RequestInit): Promise<T> => (await send(path, init)).json();

export const myJson = async <T>(path: string, init?: RequestInit): Promise<T> => (await sendAsUser(path, init)).json();

/** Server Components: Next keeps the response for this many seconds and shares it between all visitors. */
const sharedFor = (seconds: number): RequestInit => ({ next: { revalidate: seconds } });

export const api = {
  // Server Components
  /** All of them: the list page filters in the browser. One request per 100 matches, and shared between visitors. */
  upcomingMatches: async () => {
    const page = (n: number) => json<Page<MatchListItem>>(`/matches?size=100&page=${n}`, sharedFor(60));
    const first = await page(0);
    const rest = await Promise.all(Array.from({ length: Math.max(0, first.totalPages - 1) }, (_, i) => page(i + 1)));
    return [first, ...rest].flatMap((p) => p.items);
  },
  topMatches: () => json<TopMatch[]>("/matches/top?limit=3", sharedFor(60)),
  matchForPage: (id: string) => json<MatchDetail>(`/matches/${encodeURIComponent(id)}`, sharedFor(60)),

  // Browser
  match: (id: string) => json<MatchDetail>(`/matches/${encodeURIComponent(id)}`),
  /** The version in the URL is what lets the browser and the CDN keep it for a year. */
  layout: (stadiumId: string, version: number) => json<Layout>(`/stadiums/${stadiumId}/layout?v=${version}`),
  prices: (matchId: string) => json<MatchPrices>(`/matches/${matchId}/prices`),
  seatStatus: async (matchId: string, signal?: AbortSignal) =>
    new Uint8Array(await (await send(`/matches/${matchId}/seat-status`, { signal })).arrayBuffer()),

  waitingRoom: (matchId: string) => json<{ enabled: boolean; opensAt: string | null }>(`/matches/${matchId}/waiting-room`),
  waitingPlace: (matchId: string) => myJson<WaitingRoomPlace>(`/waiting-rooms/${matchId}`, { cache: "no-store" }),
  /** Safe to repeat: the first place counts. */
  joinWaitingRoom: (matchId: string) => myJson<WaitingRoomPlace>(`/waiting-rooms/${matchId}/join`, { method: "POST" }),

  /** Same origin as the page; `ws` → `wss` follows from http → https. */
  seatUpdatesUrl: (matchId: string) => `${window.location.origin.replace(/^http/, "ws")}/api/v1/matches/${matchId}/seat-updates`,

  checkout: (matchId: string, seatIndexes: number[], idempotencyKey: string) =>
    myJson<Booking>("/bookings", {
      method: "POST",
      headers: { "Content-Type": "application/json", "Idempotency-Key": idempotencyKey },
      body: JSON.stringify({ matchId, seatIndexes }),
    }),
  booking: (id: string) => myJson<Booking>(`/bookings/${encodeURIComponent(id)}`, { cache: "no-store" }),
  bookings: () => myJson<Page<Booking>>("/me/bookings?size=50", { cache: "no-store" }),
  releaseBooking: async (id: string) => {
    await sendAsUser(`/bookings/${encodeURIComponent(id)}/release`, { method: "POST" });
  },
  /** Where to pay. Asking twice gives the same open payment. */
  startPayment: (id: string) => myJson<PaymentLink>(`/bookings/${encodeURIComponent(id)}/payments`, { method: "POST" }),
  payments: (bookingId: string) => myJson<Payment[]>(`/payments?bookingId=${encodeURIComponent(bookingId)}`, { cache: "no-store" }),
};
