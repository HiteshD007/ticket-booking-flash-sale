import type { Sale } from "@/lib/api/types";

/**
 * Best open discount covering the seat (D-020). For display only: checkout re-prices on the server.
 * Works in whole paise, because 0.1 + 0.2 !== 0.3; rounds half up like the backend's PriceCalculator.
 */
export function seatPrice(basePrice: number, sales: Sale[], blockId: string, seatIndex: number) {
  const discountPercent = sales
    .filter((s) => s.scope === "ALL"
      || (s.scope === "BLOCKS" && s.blockIds.includes(blockId))
      || (s.scope === "SEATS" && s.seatIndexes.includes(seatIndex)))
    .reduce((best, s) => Math.max(best, s.discountPercent), 0);
  const paise = Math.round(basePrice * 100) * (100 - discountPercent);
  return { discountPercent, finalPrice: Math.floor((paise + 50) / 100) / 100 };
}
