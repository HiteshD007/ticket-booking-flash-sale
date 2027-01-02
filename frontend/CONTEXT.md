# Frontend Context (living map)

> Short, current snapshot for a new session. Replace stale info and don't append history.

## Status

- **Current phase:** 12 built (here: Biome lint, image without npm, health check), waiting for review.
- Build logs and concepts: `../docs/notes/phase-5-frontend.md`, `phase-6-realtime.md`, `phase-7-microservices.md`, `phase-8-queues-payments.md`, `phase-9-rate-limiting-waiting-room.md`.
- **UI redesign** (2027-01-02): built.
- **Admin pages and `/matches`** (2027-01-02): built. `e2e/admin.spec.ts`: the admin and search tests passed against main-service on test containers; the paid-refund test still needs a run on the full stack.
- `prototype/seat-map.html` is the old throwaway mock; nothing uses it.

## Versions

- Node 26 locally, 24 in Docker · Next.js 16 · React 19 · TypeScript 7 · npm · Tailwind 4 · shadcn/ui (Base UI) · TanStack Query 5 · Biome 2 · Vitest · Playwright

## How to run

- **Dev:** all backend services (see `../backend/CONTEXT.md`), then `npm run dev` → http://localhost:3000. Next forwards `/api` to `API_INTERNAL_URL` (default: the gateway, `http://localhost:8000`).
- **Paying** opens the fake gateway (http://localhost:9100, starts with the infrastructure). The login code is in auth-service's log; in Compose it's always `000000`.
- **Everything in Docker, with the nginx CDN:** `docker compose --profile app up -d --build` in `backend/` → http://localhost:8090.
- `npm run lint` (Biome, lint only; `components/ui` is left out) · `npm run typecheck` · `npm test` (unit) · `npm run e2e` (needs a running stack; `BASE_URL=http://localhost:8090` to go through nginx).

## Routes

| Route | Purpose | Rendering |
| --- | --- | --- |
| `/` | upcoming matches, venue, sale status, top sellers | server, data shared 60 s |
| `/matches` | every upcoming match by day, search, "On sale now" | server page (data shared 60 s) + client filter |
| `/admin`, `/admin/matches/new`, `/admin/matches/[id]` | matches: list, create, edit, sales, prices, waiting room, refund policy, stats, cancel or delete | client, role ADMIN |
| `/admin/stadiums`, `/new`, `/[id]` | stadiums and their layout, with a map preview | client, role ADMIN |
| `/match/[id]` | waiting room if the match has one, then seat map, selection, checkout | server page + client `WaitingRoom` → `SeatPicker` |
| `/login?next=` | phone → code; back to `next` | client form |
| `/booking/[id]` | countdown, pay, payment and refund state, release. `?returned=1` = back from the pay page | client |
| `/bookings` | history | client |

## Structure

```text
app/                    pages; providers.tsx = QueryClient + toasts
components/ui/          shadcn components (generated: `npx shadcn@latest add <name>`)
components/ground-art.tsx  the floodlit ground (SVG): home, login, waiting room
components/seat-map/    seat-picker (state, checkout) → stadium-overview (blocks) / block-view (seats)
lib/api/                types, client, session (tokens): the ONLY place with URLs and headers
lib/seats/              status decode, price, geometry (pure, unit-tested); live.ts = WebSocket hook
components/waiting-room.tsx  join → position → seat map with the time left; timing in lib/waiting-room.ts
components/admin/       admin pages; use-admin.ts = a write + reload of every ["admin", …] query
lib/api/admin.ts        admin requests
lib/stadium-draft.ts    the stadium form's numbers ↔ the API's layout · lib/matches.ts = group, search, same time
lib/checkout-key.ts     when to reuse an idempotency key
e2e/                    Playwright
../infra/nginx/         CDN stand-in
```

## Gotchas / notes

- The browser calls `/api` on its own origin (no CORS, no `NEXT_PUBLIC_API_URL`). Only server code uses `API_INTERNAL_URL`.
- **Login:** access token in memory, refresh token in an httpOnly cookie. `use-session.ts` is separate from `session.ts`, because Server Components import `client.ts` and hooks can't go there.
- `/bookings` and `/booking/[id]` are wrapped in `RequireSession`; the real protection is on the server.
- Seat status: WebSocket changes + a full reload every 30 s; polling every 2 s while the socket is down (D-026, D-027). `data-live` on the map section shows which.
- Status bits, price rounding and the 6-seat limit mirror the backend (`SeatStatusCodec`, `PriceCalculator`, R1). Change both sides together.
- Format dates and money only through `lib/format.ts`, or hydration breaks.
- **Payment state** comes from payment-service (`/payments?bookingId=`), the booking from main-service; `lib/payment-state.ts` combines them. The page must work when the payments call fails.
- **Waiting room:** the page only guides; the server refuses checkout (`NOT_ADMITTED`). It must keep polling in the background, or an admitted user loses the place after 90 s.
- **Look:** light theme only. Navy (`brand`) = bands and main buttons, red (`sale`) = only sales and running clocks, green = free seats. `font-display` (Barlow Condensed) for names, prices and timers. Pages set their own width with `wrap`, so bands can run edge to edge.
- Changing colours of a link styled with `buttonVariants(…)`: wrap it in `cn(…)`, or the original colour can win.
- `/matches` links to each match once; the browser tests rely on that. The home page shows at most 6 besides the top ones.
- **Admin log-in (dev):** +919000000001, code `000000`. `RequireAdmin` is only for a friendly page; the server checks the role.
- Admin pages read `/admin/**`, never the public URLs: those are cached, so a change would seem lost. Customers see a new match after 1–2 minutes.
- Times in admin forms are India time (`toIstInput` / `fromIstInput`), whatever the laptop's zone is.
- Fonts are downloaded during `npm run build`, so the build needs internet.
- Seat colours are theme variables in `globals.css` (`--seat-*`).
- E2E creates a new user per run and needs the fixed OTP `000000` (set in Compose). Each run keeps 2 booked seats.
