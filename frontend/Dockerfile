# syntax=docker/dockerfile:1
# Next.js image. Build context = frontend/.
#   docker build -t ticketing/frontend frontend
# Relies on `output: "standalone"` in next.config.ts. Runtime env: API_INTERNAL_URL (backend URL for server-side fetches).
#
# Three stages: deps (cached unless the lockfile changes) → build → a slim runtime with no node_modules
# and no source, only the standalone server.

ARG NODE_VERSION=24

# ── 1. Dependencies ──────────────────────────────────────────────────────────
FROM node:${NODE_VERSION}-alpine AS deps
WORKDIR /app
COPY package.json package-lock.json ./
# npm ci: exact versions from the lockfile, fails if it's out of sync (reproducible builds, unlike npm install).
RUN --mount=type=cache,target=/root/.npm npm ci

# ── 2. Build ─────────────────────────────────────────────────────────────────
FROM node:${NODE_VERSION}-alpine AS build
WORKDIR /app
COPY --from=deps /app/node_modules ./node_modules
COPY . .
ENV NEXT_TELEMETRY_DISABLED=1
RUN npm run build

# ── 3. Run ───────────────────────────────────────────────────────────────────
FROM node:${NODE_VERSION}-alpine AS run
WORKDIR /app
ENV NODE_ENV=production \
    NEXT_TELEMETRY_DISABLED=1 \
    PORT=3000 \
    HOSTNAME=0.0.0.0

# Security fixes that came out after the base image was built. npm goes: only `node` runs here, and npm brings its own
# dependencies with their own vulnerabilities.
RUN apk upgrade --no-cache && rm -rf /usr/local/lib/node_modules /usr/local/bin/npm /usr/local/bin/npx /opt/yarn*

# Non-root user (the node image ships one).
USER node

# Standalone server + the static assets it doesn't copy itself.
COPY --from=build --chown=node:node /app/.next/standalone ./
COPY --from=build --chown=node:node /app/.next/static ./.next/static
COPY --from=build --chown=node:node /app/public ./public

EXPOSE 3000
CMD ["node", "server.js"]
