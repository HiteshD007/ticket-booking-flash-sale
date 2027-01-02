// Mirrors the backend DTOs. Money arrives as JSON numbers in rupees; dates as ISO-8601 UTC strings.

export type MatchStatus = "SCHEDULED" | "COMPLETED" | "CANCELLED" | (string & {});
export type Tier = "LOWER" | "UPPER" | "HOSPITALITY" | "CORPORATE_BOX";
export type SeatType = "STANDARD" | "VIP" | "WHEELCHAIR" | "RESTRICTED_VIEW";

export interface Page<T> { items: T[]; page: number; size: number; totalElements: number; totalPages: number }

export interface MatchSummary {
  id: string; homeTeam: string; awayTeam: string; startsAt: string; status: MatchStatus; stadiumId: string;
}

export interface MatchListItem extends MatchSummary {
  stadiumName: string; openDiscountPercent: number; nextSaleStartsAt: string | null;
}

export interface TopMatch { match: MatchSummary; seatsSold: number }

export interface Sale {
  id: string; name: string; startsAt: string; endsAt: string; discountPercent: number; openNow: boolean;
  scope: "ALL" | "BLOCKS" | "SEATS"; blockIds: string[]; seatIndexes: number[];
}

export interface MatchDetail {
  id: string; homeTeam: string; awayTeam: string; startsAt: string; status: MatchStatus;
  stadium: { id: string; name: string; layoutVersion: number; totalCapacity: number };
  sales: Sale[];
  refundPolicy: { minHoursBeforeStart: number; refundPercent: number }[];
}

export interface BlockPrice {
  blockId: string; blockCode: string; standName: string; tier: Tier;
  basePrice: number; blockDiscountPercent: number; blockFinalPrice: number;
}

export interface MatchPrices { matchId: string; activeSales: Sale[]; blocks: BlockPrice[] }

export interface LayoutSeat { index: number; number: number; type: SeatType; active: boolean }
export interface LayoutRow { label: string; seats: LayoutSeat[] }
export interface LayoutBlock { id: string; code: string; tier: Tier; covered: boolean; rows: LayoutRow[] }
export interface LayoutStand { id: string; name: string; gateNumber: string | null; blocks: LayoutBlock[] }
export interface Layout {
  stadiumId: string; name: string; layoutVersion: number; totalCapacity: number; seatCount: number; stands: LayoutStand[];
}

export interface AdminStadium {
  id: string; name: string; country: string; state: string | null; totalCapacity: number; layoutVersion: number; hasMatches: boolean;
}
export interface AdminMatch { match: MatchDetail; prices: MatchPrices; editable: boolean; deletable: boolean }
export interface SalesStats {
  seats: number; sold: number; blocked: number; revenue: number;
  blocks: { standName: string; blockCode: string; seats: number; sold: number; blocked: number; revenue: number }[];
}
export interface AdminWaitingRoom { enabled: boolean; opensAt: string | null; maxActive: number | null }

export type BookingStatus = "PENDING_PAYMENT" | "CONFIRMED" | "EXPIRED" | "FAILED" | "CANCELLED";

export interface Booking {
  id: string; matchId: string; status: BookingStatus; expiresAt: string; payBy: string; totalAmount: number; createdAt: string;
  seats: { seatIndex: number; standName: string; blockCode: string; rowLabel: string; seatNumber: number; price: number }[];
}

/** ahead is null until the room opens; shoppingUntil only while ADMITTED. */
export interface WaitingRoomPlace {
  state: "NO_ROOM" | "NOT_JOINED" | "WAITING" | "ADMITTED";
  ahead: number | null; waiting: number; opensAt: string | null; shoppingUntil: string | null; pollAfterMs: number;
}

export interface PaymentLink { paymentId: string; checkoutUrl: string; payBy: string }

export interface Payment {
  id: string; status: "CREATED" | "CAPTURED" | "FAILED" | "REFUND_PENDING" | "REFUNDED"; amount: number; createdAt: string;
}
