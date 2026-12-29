# Agent Guide: Cricket Ticket Booking & Flash Sale

Shared rules for every session. Claude Code loads this file when it starts in the root, `backend/` or `frontend/`.

## Project

A **learning project** for system design: cricket match ticket booking with flash sales.

- `backend/`: Spring Boot microservices. Opened in IntelliJ. See `backend/CLAUDE.md`.
- `frontend/`: Next.js with a 2D stadium seat map (D-012). Opened in VS Code. See `frontend/CLAUDE.md`.
- `docs/PLAN.md`: phase roadmap and progress tracker. **This is the source of truth for where we are.**
- `docs/DECISIONS.md`: decision log (D-001, D-002, …). Check it before proposing anything that might contradict a past decision.
- `docs/requirements.md`: final requirements spec (F#, A#, R#).
- `docs/notes/phase-N-<name>.md`: per phase, a **short build log** (what was built + why) and a **Concepts** section, which is the user's study list for after the project and for interviews. Each entry: **name**, a 1–2 line *what*, **where it's used here** (file/endpoint), and **interview angles** (likely questions, trade-offs). Add an entry whenever code uses a concept worth knowing. Answer the user's "explain now" questions briefly and record them as entries too. Phase 0 and the start of Phase 1 hold full teaching notes.
- Root (VS Code): cross-cutting work such as CI/CD, K8s and API contracts. Kubernetes files: `k8s/`, started by `backend/scripts/k8s.mjs`. Backend Docker Compose lives in `backend/compose.yaml`; the Java services share `backend/Dockerfile`, the frontend has its own. CI: `.github/workflows/ci.yml`.

## How to work with this user (must follow)

1. **Build first, theory last** (changed 2026-12-23). Finish the project phase by phase; the theory pass comes at the end. Don't teach unless asked.
2. **Claude writes the code; the user reviews it.** Keep the phase order: no later-phase concepts built early.
3. **Plan before any implementation.** One short plan per phase (or chunk). Wait for approval before writing code.
4. **Docs and comments:** brief and easy to scan, no filler. Always say *why this choice over the alternatives*.
5. Never tick boxes or write "Learnt" notes in `docs/PLAN.md` yourself. Those are the user's. You may suggest them.
6. Once the user agrees to a key decision, add it to `docs/DECISIONS.md` (next D-id) and put the full explanation in the phase notes file.

## Learner profile (pitch explanations to this)

- **Backend background:** TypeScript backends. Use TS/Node analogies when explaining Java/Spring.
- **Spring Boot:** about 10 days in. Knows folder structure, annotations, DI at a basic level. Teach internals (IoC container, bean lifecycle, proxies, `@Transactional`) properly.
- **Next.js:** knows React and file-based routing. New: SSR, SSG, ISR, Server Components, caching.
- **Postgres:** basic SQL. Weak on subqueries, `IN`/`EXISTS`, `EXCEPT`, `GROUP BY`/`HAVING`. Give practice queries.
- **Redis:** has used it for caching, ZSET leaderboards and pub/sub conceptually, but hasn't written the code for ZSET or pub/sub.

## Session start checklist

1. Read the Overview table in `docs/PLAN.md` to find the current phase. From a subfolder, the path is `../docs/PLAN.md`.
2. In the current phase's notes file, look for a **"⏸ Resume here"** marker. That's where we stopped. Remove the marker once that point is done.
3. Read the `CONTEXT.md` of the folder you're working in. It's a map, so don't scan the whole codebase.
4. Open source files only when the task needs them.

## Session end checklist

- Update the relevant `CONTEXT.md`: structure, what's done, the next step, any gotchas. Keep it short and replace old text rather than appending forever.
- Put a **"⏸ Resume here"** marker in the phase notes file, with any pending question and what comes after it.

## Environment

- Windows 11. Shells: PowerShell and Git Bash.
- `rtk` CLI proxy is installed (see the user's global config).
