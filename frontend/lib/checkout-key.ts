import { ApiError } from "@/lib/api/client";

/**
 * Idempotency key per checkout attempt (Phase 3). A retry after an unclear failure (no response, 5xx) reuses
 * the key: the first request may have worked, and the server then returns that booking instead of holding
 * twice. A clear answer (success or 4xx), or different seats, means the next try is a new attempt.
 */
export function createCheckoutKeys(newKey: () => string = () => crypto.randomUUID()) {
  let attempt: { seats: string; key: string } | null = null;
  return {
    keyFor(seatIndexes: number[]): string {
      const seats = [...seatIndexes].sort((a, b) => a - b).join(",");
      if (attempt?.seats !== seats) attempt = { seats, key: newKey() };
      return attempt.key;
    },
    settle(error?: unknown) {
      if (!error || !isUnclear(error)) attempt = null;
    },
  };
}

export const isUnclear = (e: unknown) => !(e instanceof ApiError) || e.status === 0 || e.status >= 500;
