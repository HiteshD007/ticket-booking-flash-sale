package com.cricket.ticketing.seat.service;

import com.cricket.ticketing.seat.entity.MatchSeatEntity;
import com.cricket.ticketing.seat.repository.SeatStatusRow;

import java.util.Arrays;
import java.util.List;

/**
 * Packs seat statuses into 2 bits per seat, 4 seats per byte, in seat_index order (D-008).
 *
 *   byte i>>2, bits (i&3)*2 … +1   →   seat i is the lowest 2 bits of byte 0, seat 1 the next 2, …
 *
 * Client decode (TS): (buf[i >> 2] >> ((i & 3) * 2)) & 0b11
 * 100K seats → 25 KB, versus several MB of JSON with a UUID per seat.
 */
public final class SeatStatusCodec {

    public static final int AVAILABLE = 0;
    public static final int HELD = 1;      // a live Redis hold, or match_seats.status with a Postgres strategy
    public static final int BOOKED = 2;
    public static final int BLOCKED = 3;

    private SeatStatusCodec() { }

    public static byte[] encode(int seatCount, List<SeatStatusRow> rows) {
        byte[] out = new byte[(seatCount + 3) / 4];
        // Default every slot to BLOCKED (0b11): an inactive seat has no match_seats row, and it must
        // never show as free.
        Arrays.fill(out, (byte) 0xFF);
        for (SeatStatusRow row : rows) {
            set(out, row.seatIndex(), code(row.status()));
        }
        return out;
    }

    public static int get(byte[] buf, int seatIndex) {
        return (buf[seatIndex >> 2] >> ((seatIndex & 3) * 2)) & 0b11;
    }

    static void set(byte[] buf, int seatIndex, int code) {
        int shift = (seatIndex & 3) * 2;
        int cleared = buf[seatIndex >> 2] & ~(0b11 << shift);
        buf[seatIndex >> 2] = (byte) (cleared | (code << shift));
    }

    static int code(MatchSeatEntity.Status status) {
        return switch (status) {   // exhaustive switch: a new enum value is a compile error here, not a silent bug
            case AVAILABLE -> AVAILABLE;
            case HELD -> HELD;
            case BOOKED -> BOOKED;
            case BLOCKED -> BLOCKED;
        };
    }
}
