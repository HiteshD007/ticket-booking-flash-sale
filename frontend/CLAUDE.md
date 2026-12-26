# Frontend Agent Guide

Loaded together with the root `../CLAUDE.md` (the teaching rules live there).

**Start here:** @CONTEXT.md, the living map of the frontend. Read it instead of scanning the code.

## Stack

- Next.js (App Router), TypeScript
- shadcn/ui components on Tailwind; prefer them over hand-styled elements
- Seat map: 2D SVG, stadium overview → block (D-023, D-024)
- Opened in VS Code.

## Conventions

- Server Components by default; add `"use client"` only where needed (seat map, seat selection).
- API calls live in one place (`lib/api`). Components never call `fetch` with hard-coded URLs.
- The browser calls `/api` on its own origin; server code uses `API_INTERNAL_URL`.
- Calls for the user's own data go through `sendAsUser` in `lib/api/client.ts` (adds the token, refreshes once on a 401).
- Comments explain **why**, not what.

## Keep CONTEXT.md updated

When routes, components, state or the run commands change, update `CONTEXT.md` in the same session.
