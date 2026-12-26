# Phase 5: Frontend (build log + concepts)

> Build-first mode. **Concepts** = study list for after the project and for interviews:
> what it is · where it's used here · interview angles.

## Build log

### Match list, seat map, checkout, booking pages, nginx ✅ (2026-12-23)

- **Pages:** `/`, `/match/[id]`, `/booking/[id]`, `/bookings`. All URLs live in `lib/api/client.ts`; seat logic (decode, price, positions) is plain functions in `lib/`.
- **Seat map:** overview → block, all SVG (D-023, D-024). A stand only gets rings for the tiers it has.
- **Checkout:** the idempotency key is reused only when the outcome is unclear (no response or 5xx).
- **Backend additions:** `POST /dev/bookings/{id}/pay` (off by default, D-025), ETags on public GETs, and venue + sale status in the match list (F2 needed them).
- **nginx** (`infra/nginx/nginx.conf`): one origin on port 8090, caches public reads, follows our `Cache-Control`.

**60K-seat stadium** (10 stands × 12 blocks, one laptop, through nginx):

| | Result |
| --- | --- |
| Page to usable map | ~360 ms |
| Layout | 3.6 MB of JSON → 206 KB gzipped, then cached for a year |
| Seat status, every 2 s | 15 KB → ~100 bytes gzipped (nearly every seat was free; a busy match compresses less) |
| Opening a block | ~80 ms, 575 SVG elements |
| Main thread blocked > 50 ms | never |

## Plan (approved 2026-12-23)

1. **Setup:** Next.js 16 (App Router), React 19, TypeScript, npm, shadcn/ui (on Tailwind), TanStack Query. Typed client in `lib/api`, errors by `code`, seed user as `X-User-Id` until Phase 7.
2. **Match list** (`/`, upcoming + top-selling, data cached 60 s) and **match page** (`/match/[id]`).
3. **Seat map:** SVG, overview → block (D-023), positions calculated in the browser (D-024), hover details, status polled every 2 s until Phase 6.
4. **Selection and checkout:** max 6, one idempotency key per attempt. 409 → refresh and drop taken seats. 503 → retry with the same key.
5. **Booking page** (countdown, test pay, cancel) and **history**. Real payments are Phase 8 (D-025).
6. **nginx as a local CDN:** one origin for the app and `/api`, honours our cache headers, gzip, ETags. Bookings never cached.
7. **Checks:** unit tests, one browser test of the full flow, a 60K-seat stadium for map speed; docs.

## Concepts

### Server vs Client Components

**What:** Server Components render on the server and send no JS for themselves. `"use client"` marks what needs state, events or browser APIs.
**Where:** pages fetch the match on the server; `SeatPicker` and `BookingView` are client.
**Interview:** props crossing the boundary must be serializable. Why not all client? A slower first paint, more JS, worse SEO.

### Rendering modes (SSG, ISR, SSR, CSR)

**What:** HTML made at build time / rebuilt every N seconds / per request / in the browser.
**Where:** `/` and `/match/[id]` render per request with data shared for 60 s (`next: { revalidate: 60 }`); the `/bookings` shell is static and its data is CSR.
**Interview:** pick by who shares the page and how fresh it must be. Why isn't the list ISR? It would be built with the image, when no backend is running (`connection()` prevents that).

### Hydration

**What:** React attaches to the server's HTML in the browser; both must render the same thing.
**Where:** `lib/format.ts` fixes the locale and time zone; positions are rounded.
**Interview:** typical mismatches: `Date.now()`, time zones, random ids, `window` checks.

### Server state vs client state

**What:** server state is a cached copy of someone else's data (it goes stale); client state is yours.
**Where:** TanStack Query for layout, prices and status; `useState` for the selection.
**Interview:** why no Redux? Most "global state" is really server state.

### SVG vs Canvas, level of detail

**What:** SVG = DOM elements with free events and accessibility; Canvas = pixels, fast but you do hit-testing yourself.
**Where:** `StadiumOverview` (blocks), `BlockView` (seats). `memo` re-renders only seats whose status changed.
**Interview:** first draw less (level of detail), only then draw faster.

### Polling

**What:** ask every N seconds.
**Where:** seat status every 2 s; stops while the tab is hidden.
**Interview:** simple, and it caches well at the CDN; but always up to N s late, and most answers are "no change". Vs SSE / WebSocket (Phase 6).

### CDN / reverse-proxy cache

**What:** a shared cache in front of the origin; many users, one backend request.
**Where:** `infra/nginx/nginx.conf`; the `X-Cache-Status` header shows HIT / MISS / REVALIDATED.
**Interview:** `proxy_cache_lock` (stampede), serving stale on errors (availability over freshness), never caching private responses. Each cache layer adds its own max-age to the staleness.

### ETag and 304

**What:** a version tag of the response. The client sends it back; if nothing changed, the server answers 304 with no body.
**Where:** `EtagConfig` (hash of the body), `proxy_cache_revalidate`.
**Interview:** it saves bandwidth, not server work (the body is still built). `max-age` avoids the request; ETag makes the request cheap.

### Same origin vs CORS

**What:** browsers block cross-origin reads unless the server allows them.
**Where:** avoided: nginx (and a Next rewrite in dev) serves the app and `/api` from one origin.
**Interview:** CORS protects users, not the API; curl ignores it. A preflight adds a round trip per custom header request.

## Status

Phase 5 built. PLAN.md items the user may tick: all 8 Phase 5 items. The active ⏸ marker is in `phase-6-realtime.md`.
