import { useQueryClient } from "@tanstack/react-query";
import { useEffect, useMemo, useState } from "react";
import { api } from "@/lib/api/client";
import { type SeatChanges, withChanges } from "./status";

/** A loaded status can be this old: the browser, nginx and the backend each keep it for about a second. */
export const SETTLE_MS = 5_000;
const KEEP_MS = 2 * SETTLE_MS;
/** The server sends a heartbeat every 25 s. Two missed → the connection is dead, even if the browser hasn't noticed. */
const SILENCE_MS = 60_000;

/** Random, so 10,000 browsers don't all come back in the same second after a restart. Doubles up to 30 s. */
export const reconnectDelay = (attempt: number, random = Math.random()) => 500 + random * Math.min(30_000, 1_000 * 2 ** attempt);

/** Changes of the last seconds, put back on top of a freshly loaded status that may be older than they are. */
export function createRecentChanges(now: () => number = Date.now) {
  let log: { at: number; changes: SeatChanges }[] = [];
  return {
    add(changes: SeatChanges) {
      log = log.filter((e) => now() - e.at < KEEP_MS);
      log.push({ at: now(), changes });
    },
    applyTo: (buf: Uint8Array<ArrayBuffer>) =>
      log.filter((e) => now() - e.at < KEEP_MS).reduce((b, e) => withChanges(b, e.changes), buf),
  };
}

/**
 * Keeps the ["seat-status", matchId] query up to date over a WebSocket (D-026).
 *
 * `live` turns true only once the socket has been open for SETTLE_MS. Until then the caller keeps polling: a change
 * made just before we connected is in no message, and a cached status may not have it yet.
 */
export function useLiveSeats(matchId: string) {
  const queryClient = useQueryClient();
  const [live, setLive] = useState(false);
  // biome-ignore lint/correctness/useExhaustiveDependencies: another match must start with an empty list
  const recent = useMemo(() => createRecentChanges(), [matchId]);

  useEffect(() => {
    const queryKey = ["seat-status", matchId];
    let socket: WebSocket;
    let attempt = 0;
    let retry: ReturnType<typeof setTimeout>, settle: typeof retry, silence: typeof retry;

    const connect = () => {
      socket = new WebSocket(api.seatUpdatesUrl(matchId));
      heard();
      socket.onopen = () => {
        settle = setTimeout(() => {
          attempt = 0; // not in onopen: a server that accepts and drops us right away must still be backed off from
          setLive(true);
          queryClient.invalidateQueries({ queryKey }); // the last reload that could have missed something
        }, SETTLE_MS);
      };
      socket.onmessage = (e: MessageEvent<string>) => {
        heard();
        const { seats } = JSON.parse(e.data) as { seats: SeatChanges };
        if (Object.keys(seats).length === 0) return; // heartbeat
        recent.add(seats);
        queryClient.setQueryData<Uint8Array>(queryKey, (buf) => buf && withChanges(buf, seats));
      };
      socket.onclose = lost;
    };
    const heard = () => {
      clearTimeout(silence);
      silence = setTimeout(lost, SILENCE_MS);
    };
    const drop = () => {
      clearTimeout(settle);
      clearTimeout(silence);
      socket.onopen = socket.onmessage = socket.onclose = null; // on a dead network, onclose can come a minute late
      socket.close();
    };
    const lost = () => {
      drop();
      setLive(false);
      retry = setTimeout(connect, reconnectDelay(attempt++));
    };

    connect();
    return () => {
      drop();
      clearTimeout(retry);
      setLive(false);
    };
  }, [matchId, queryClient, recent]);

  return { live, applyRecent: recent.applyTo };
}
