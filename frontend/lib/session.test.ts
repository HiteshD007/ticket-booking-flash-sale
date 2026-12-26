import { beforeEach, describe, expect, it, vi } from "vitest";
import { safeNext } from "@/lib/login-redirect";

const user = { id: "u", phone: "+919876543210", name: null, role: "USER" };
let calls: { path: string; auth: string | null }[];
let refreshStatus: number, validToken: string, issued: number;

/** A tiny server: hands out tokens t1, t2, … and accepts only `validToken`. */
beforeEach(() => {
  calls = []; refreshStatus = 200; validToken = "t1"; issued = 0;
  const store = new Map([["signed-in", "1"]]);
  vi.stubGlobal("localStorage", { getItem: (k: string) => store.get(k) ?? null, setItem: (k: string, v: string) => store.set(k, v), removeItem: (k: string) => store.delete(k) });
  vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
    const path = url.replace(/^.*\/api\/v1/, ""), auth = new Headers(init?.headers).get("Authorization");
    calls.push({ path, auth });
    if (path === "/auth/refresh") return Response.json(refreshStatus === 200 ? { accessToken: `t${++issued}`, expiresInSeconds: 900, user } : { code: "X", detail: "no" }, { status: refreshStatus });
    return auth === `Bearer ${validToken}` ? Response.json({ items: [] }) : Response.json({ code: "UNAUTHORIZED" }, { status: 401 });
  });
  vi.resetModules();
});
const load = async () => ({ api: (await import("@/lib/api/client")).api, session: await import("@/lib/api/session") });

describe("session", () => {
  it("many requests at once share one refresh", async () => {
    const { api, session } = await load();
    await Promise.all([api.bookings(), api.bookings(), api.bookings()]);
    expect(calls.filter((c) => c.path === "/auth/refresh")).toHaveLength(1);
    expect(session.getSession()).toEqual({ status: "signed-in", user });
  });
  it("a rejected token is refreshed once and the request repeated", async () => {
    const { api } = await load();
    await api.bookings();
    validToken = "t2"; // e.g. auth-service has a new key
    await api.bookings();
    expect(calls.slice(-3).map((c) => c.auth ?? c.path)).toEqual(["Bearer t1", "/auth/refresh", "Bearer t2"]);
  });
  it("an ended session signs out; an unreachable server doesn't", async () => {
    const { api, session } = await load();
    refreshStatus = 503;
    await expect(api.bookings()).rejects.toMatchObject({ status: 503 });
    expect(session.getSession().status).toBe("signed-in");
    refreshStatus = 401;
    await expect(api.bookings()).rejects.toMatchObject({ status: 401 });
    expect(session.getSession().status).toBe("signed-out");
    const before = calls.length;
    await expect(api.bookings()).rejects.toMatchObject({ code: "NOT_SIGNED_IN" });
    expect(calls.length).toBe(before); // nothing to refresh with, so no request
  });
});

it("after login, only paths on this site are followed", () => {
  expect(safeNext("/match/1?x=2")).toBe("/match/1?x=2");
  for (const bad of ["https://evil.example", "//evil.example", "/\\evil.example", "/\t/evil.example", "javascript:alert(1)", undefined, ["/a"]]) expect(safeNext(bad)).toBe("/");
});
