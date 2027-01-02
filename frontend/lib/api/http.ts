/**
 * Two base URLs, because this file runs in two places:
 *  - browser: same origin ("/api/..."), so no CORS, and the CDN can cache public responses
 *  - Next server: straight to the API gateway; a relative URL means nothing there
 */
const BASE = typeof window === "undefined" ? (process.env.API_INTERNAL_URL ?? "http://localhost:8000") : "";

/** `code` is the backend's stable error code (D-016): switch on it, never on the message. status 0 = no response at all. */
export class ApiError extends Error {
  constructor(readonly status: number, readonly code: string, message: string) {
    super(message);
    this.name = "ApiError";
  }
}

export async function send(path: string, init?: RequestInit): Promise<Response> {
  let res: Response;
  try {
    res = await fetch(`${BASE}/api/v1${path}`, init);
  } catch (e) {
    if (e instanceof DOMException && e.name === "AbortError") throw e;
    throw new ApiError(0, "NETWORK", "Can't reach the server. Check your connection and try again.");
  }
  if (res.ok) return res;
  // A proxy in between can answer with HTML, so the body isn't always a ProblemDetail.
  const problem = await res.json().catch(() => null);
  // VALIDATION_FAILED lists what's wrong with each field; "Validation failed" alone helps nobody.
  const fields = (problem?.errors as { field: string; message: string }[] | undefined)?.map((e) => `${e.field} ${e.message}`).join(", ");
  throw new ApiError(res.status, problem?.code ?? "UNKNOWN", fields || (problem?.detail ?? "Something went wrong. Please try again."));
}
