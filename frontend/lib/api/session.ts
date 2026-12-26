import { ApiError, send } from "./http";

/**
 * The login, for this tab (D-029).
 *  - Access token (15 min): only in memory. Nothing on disk for an injected script to pick up later.
 *  - Refresh token (30 days): an httpOnly cookie. This code can't read it; the browser sends it to /auth only.
 * After a reload the memory is empty, so the cookie is exchanged for a new access token.
 */
export interface User { id: string; phone: string; name: string | null; role: "USER" | "ADMIN" }
interface LoginResponse { accessToken: string; expiresInSeconds: number; user: User }
/** user is null while signed-in if the server couldn't be reached yet. */
export interface Session { status: "loading" | "signed-out" | "signed-in"; user: User | null }

export const LOADING: Session = { status: "loading", user: null };
/** Not a secret: just "a cookie probably exists", so anonymous visitors don't cause a failing refresh on every page. */
const HINT = "signed-in";
const REFRESH_EARLY_MS = 30_000;

let session = LOADING;
let token: { value: string; refreshAt: number } | null = null;
let refreshing: Promise<string> | null = null;
const listeners = new Set<() => void>();

function set(next: Session) {
  session = next;
  for (const l of listeners) l();
}

function accept(r: LoginResponse): string {
  token = { value: r.accessToken, refreshAt: Date.now() + r.expiresInSeconds * 1000 - REFRESH_EARLY_MS };
  localStorage.setItem(HINT, "1");
  set({ status: "signed-in", user: r.user });
  return r.accessToken;
}

function signedOut() {
  token = null;
  localStorage.removeItem(HINT); // the other tabs hear this (storage event)
  set({ status: "signed-out", user: null });
}

const post = (path: string, body?: unknown) => send(`/auth/${path}`, {
  method: "POST", ...(body !== undefined && { headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) }),
});

/** Shared: ten requests that notice an expired token at once cause one refresh. */
function refresh(): Promise<string> {
  refreshing ??= post("refresh").then(async (res) => accept(await res.json())).catch((e) => {
    if (e instanceof ApiError && e.status === 401) signedOut();
    else if (session.status === "loading") set({ status: "signed-in", user: null }); // server unreachable ≠ logged out
    throw e;
  }).finally(() => { refreshing = null; });
  return refreshing;
}

export async function accessToken(): Promise<string> {
  if (token && Date.now() < token.refreshAt) return token.value;
  if (!localStorage.getItem(HINT)) throw new ApiError(401, "NOT_SIGNED_IN", "Please log in.");
  return refresh();
}
export function dropAccessToken() { token = null; }

export const requestOtp = async (phone: string): Promise<{ resendAfterSeconds: number }> => (await post("otp", { phone })).json();
export const logIn = async (phone: string, code: string) => { accept(await (await post("login", { phone, code })).json()); };
/** Signed out here only once the server has ended the session; otherwise the cookie would still be valid. */
export const logOut = async () => { await post("logout"); signedOut(); };

/** Call once per page load. Returns the cleanup. */
export function startSession(): () => void {
  if (session.status === "loading") {
    if (localStorage.getItem(HINT)) refresh().catch(() => {});
    else set({ status: "signed-out", user: null });
  }
  const onStorage = (e: StorageEvent) => {
    if (e.key !== HINT) return;
    if (e.newValue) refresh().catch(() => {});
    else { token = null; set({ status: "signed-out", user: null }); }
  };
  window.addEventListener("storage", onStorage);
  return () => window.removeEventListener("storage", onStorage);
}

export function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}
export const getSession = () => session;
