import type { NextConfig } from "next";

const api = process.env.API_INTERNAL_URL ?? "http://localhost:8000";

const config: NextConfig = {
  output: "standalone", // the Docker image copies only the files the server needs
  // The browser always calls /api on its own origin, so there's no CORS. In Docker, nginx routes /api to
  // the gateway before it gets here; this rewrite does the same job for `npm run dev`.
  rewrites: async () => [{ source: "/api/:path*", destination: `${api}/api/:path*` }],
};

export default config;
