"use client";

import { useEffect, useState } from "react";

/** Counts down to server times with the browser's clock, so it can be a little off. The server has the last word. */
export function useMillisLeft() {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), 500);
    return () => clearInterval(t);
  }, []);
  return (until: string) => new Date(until).getTime() - now;
}
