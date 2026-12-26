"use client";

import { useSyncExternalStore } from "react";
import { LOADING, getSession, subscribe } from "./session";

/** Apart from session.ts, because client.ts (also used by Server Components) imports that, and hooks can't go there. */
export const useSession = () => useSyncExternalStore(subscribe, getSession, () => LOADING);
