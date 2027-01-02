import { myJson, sendAsUser } from "./client";
import type { AdminMatch, AdminStadium, AdminWaitingRoom, MatchDetail, MatchListItem, Page, SalesStats, Tier } from "./types";

export interface LayoutRequest {
  stands: { name: string; gateNumber: string | null; blocks: {
    code: string; tier: Tier; covered: boolean; rows: { label: string; seatCount: number; specialSeats?: { number: number; type: string }[] }[];
  }[] }[];
}
export interface StadiumInput { name: string; country: string; state: string | null }
export interface MatchInput { homeTeam: string; awayTeam: string; startsAt: string }
export type PriceInput = { blockId: string; price: number }[];
export interface SaleInput {
  name: string; startsAt: string; durationMinutes: number; discountPercent: number;
  scope: "ALL" | "BLOCKS" | "SEATS"; blockIds: string[]; seatIndexes: number[];
}

const body = (method: "POST" | "PUT", data: unknown): RequestInit =>
  ({ method, headers: { "Content-Type": "application/json" }, body: JSON.stringify(data) });
const get = <T>(path: string) => myJson<T>(`/admin${path}`, { cache: "no-store" });
const save = <T = unknown>(method: "POST" | "PUT", path: string, data: unknown) => myJson<T>(`/admin${path}`, body(method, data));
const remove = async (path: string) => { await sendAsUser(`/admin${path}`, { method: "DELETE" }); };

/** The server checks the role on every one of these. */
export const adminApi = {
  stadiums: () => get<AdminStadium[]>("/stadiums"),
  createStadium: (s: StadiumInput) => save<AdminStadium>("POST", "/stadiums", s),
  updateStadium: (id: string, s: StadiumInput) => save("PUT", `/stadiums/${id}`, s),
  saveLayout: (id: string, layout: LayoutRequest) => save("PUT", `/stadiums/${id}/layout`, layout),
  deleteStadium: (id: string) => remove(`/stadiums/${id}`),

  matches: (past: boolean, page: number) => get<Page<MatchListItem>>(`/matches?past=${past}&page=${page}&size=25`),
  match: (id: string) => get<AdminMatch>(`/matches/${encodeURIComponent(id)}`),
  createMatch: (m: MatchInput & { stadiumId: string; prices: PriceInput }) => save<MatchDetail>("POST", "/matches", m),
  updateMatch: (id: string, m: MatchInput) => save("PUT", `/matches/${id}`, m),
  deleteMatch: (id: string) => remove(`/matches/${id}`),
  cancelMatch: (id: string) => save("POST", `/matches/${id}/cancel`, {}),
  savePrices: (id: string, prices: PriceInput) => save("PUT", `/matches/${id}/block-prices`, { prices }),
  saveRefundPolicy: (id: string, tiers: MatchDetail["refundPolicy"]) => save("PUT", `/matches/${id}/refund-policy`, { tiers }),
  stats: (id: string) => get<SalesStats>(`/matches/${id}/stats`),

  createSale: (matchId: string, s: SaleInput) => save("POST", `/matches/${matchId}/sales`, s),
  updateSale: (matchId: string, saleId: string, s: SaleInput) => save("PUT", `/matches/${matchId}/sales/${saleId}`, s),
  deleteSale: (matchId: string, saleId: string) => remove(`/matches/${matchId}/sales/${saleId}`),

  waitingRoom: (matchId: string) => get<AdminWaitingRoom>(`/matches/${matchId}/waiting-room`),
  saveWaitingRoom: (matchId: string, r: { opensAt: string; maxActive: number }) => save("PUT", `/matches/${matchId}/waiting-room`, r),
  removeWaitingRoom: (matchId: string) => remove(`/matches/${matchId}/waiting-room`),
};
