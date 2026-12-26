/** 2 bits per seat, 4 seats per byte, in seat_index order (D-008). Must match the backend's SeatStatusCodec. */
export const SeatStatus = { AVAILABLE: 0, HELD: 1, BOOKED: 2, BLOCKED: 3 } as const;
export type SeatStatus = (typeof SeatStatus)[keyof typeof SeatStatus];

export function statusAt(buf: Uint8Array, seatIndex: number): SeatStatus {
  const byte = buf[seatIndex >> 2];
  if (byte === undefined) return SeatStatus.BLOCKED; // out of range: never show it as free
  return ((byte >> ((seatIndex & 3) * 2)) & 0b11) as SeatStatus;
}

/** Live changes, as the server sends them: status → seat indexes. */
export type SeatChanges = Partial<Record<keyof typeof SeatStatus, number[]>>;

/** Returns a new buffer: React and TanStack Query only notice a change when the reference changes. */
export function withChanges(buf: Uint8Array, changes: SeatChanges): Uint8Array<ArrayBuffer> {
  const copy = new Uint8Array(buf);
  for (const [name, seats] of Object.entries(changes)) {
    const code = SeatStatus[name as keyof typeof SeatStatus];
    if (code === undefined) continue; // a status added later: the next full reload covers it
    for (const i of seats) {
      if (i >> 2 >= copy.length) continue;
      const shift = (i & 3) * 2;
      copy[i >> 2] = (copy[i >> 2]! & ~(0b11 << shift)) | (code << shift);
    }
  }
  return copy;
}

export function countAvailable(buf: Uint8Array, seatIndexes: number[]): number {
  let n = 0;
  for (const i of seatIndexes) if (statusAt(buf, i) === SeatStatus.AVAILABLE) n++;
  return n;
}
