/**
 * Passes the browser's /api requests on to the RearView server, so the web app and the API share one origin: no
 * CORS, and the server's address can change without rebuilding the pages.
 *
 * Only the headers the API uses cross in either direction. Cookies, the browser's Host and anything else stay
 * behind, and the server's own address never reaches the browser, not even in a Location header.
 */

/** Request headers the API reads. Authorization carries an admin's session token. */
const REQUEST_HEADERS = ["accept", "authorization", "content-type"] as const;

/** Response headers worth passing back. WWW-Authenticate tells the admin pages to sign in again. */
const RESPONSE_HEADERS = ["cache-control", "content-type", "location", "retry-after", "www-authenticate"] as const;

export const DEFAULT_API_URL = "http://localhost:8080";

/** The largest request body passed on, the same as the server's own limit: a feed's settings are a few KB. */
export const MAX_BODY_BYTES = 64 * 1024;

/** The RearView server's base URL, from REARVIEW_API_URL. */
export function apiBase(env: Record<string, string | undefined> = process.env): URL {
  const raw = env.REARVIEW_API_URL?.trim() || DEFAULT_API_URL;
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    throw new Error("REARVIEW_API_URL is not a valid URL");
  }
  if (url.protocol !== "http:" && url.protocol !== "https:") {
    throw new Error("REARVIEW_API_URL must start with http:// or https://");
  }
  if (url.username || url.password || url.search || url.hash) {
    throw new Error("REARVIEW_API_URL must be a plain base URL, with no credentials, query or fragment");
  }
  return url;
}

/** Where a request to this app's /api/... goes on the server, or null if it is not an /api request. */
export function upstreamUrl(requestUrl: string, base: URL): URL | null {
  const incoming = new URL(requestUrl);
  // URL parsing has already resolved any dot segments, so a path that still starts with /api/ stays under it.
  if (!incoming.pathname.startsWith("/api/")) {
    return null;
  }
  const out = new URL(base);
  out.pathname = base.pathname.replace(/\/+$/, "") + incoming.pathname;
  out.search = incoming.search;
  return out;
}

/** A Location the server sent, made relative when it points back at the server itself. */
export function publicLocation(location: string, base: URL): string {
  let url: URL;
  try {
    url = new URL(location, base);
  } catch {
    return location;
  }
  if (url.origin !== base.origin) {
    return location;
  }
  const prefix = base.pathname.replace(/\/+$/, "");
  const path = prefix && url.pathname.startsWith(prefix + "/") ? url.pathname.slice(prefix.length) : url.pathname;
  return path + url.search + url.hash;
}

/**
 * The request's body, read into memory only up to {@link MAX_BODY_BYTES}: null when it is larger, whether or not it
 * says so in Content-Length, so one request cannot make this process hold as much as it is sent.
 */
export async function readLimited(request: Request, max: number = MAX_BODY_BYTES): Promise<ArrayBuffer | null> {
  const declared = Number(request.headers.get("content-length") ?? "0");
  if (declared > max) {
    return null;
  }
  if (request.body === null) {
    return new ArrayBuffer(0);
  }
  const reader = request.body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) {
      break;
    }
    total += value.byteLength;
    if (total > max) {
      await reader.cancel();
      return null;
    }
    chunks.push(value);
  }
  const body = new Uint8Array(total);
  let at = 0;
  for (const chunk of chunks) {
    body.set(chunk, at);
    at += chunk.byteLength;
  }
  return body.buffer;
}

function errorResponse(status: number, error: string): Response {
  return Response.json({ error }, { status, headers: { "cache-control": "no-store" } });
}

/** Sends one request on to the server and returns its answer, or 502 when the server cannot be reached. */
export async function forward(request: Request, base: URL, fetchImpl: typeof fetch = fetch): Promise<Response> {
  const target = upstreamUrl(request.url, base);
  if (target === null) {
    return errorResponse(404, "not found");
  }
  const headers = new Headers();
  for (const name of REQUEST_HEADERS) {
    const value = request.headers.get(name);
    if (value !== null) {
      headers.set(name, value);
    }
  }
  const hasBody = request.method !== "GET" && request.method !== "HEAD";
  const body = hasBody ? await readLimited(request) : undefined;
  if (body === null) {
    return errorResponse(413, `the request body is larger than ${MAX_BODY_BYTES} bytes`);
  }
  let upstream: Response;
  try {
    upstream = await fetchImpl(target, {
      method: request.method,
      headers,
      body,
      redirect: "manual",
      cache: "no-store",
    });
  } catch {
    return errorResponse(502, "the RearView server cannot be reached");
  }
  const out = new Headers();
  for (const name of RESPONSE_HEADERS) {
    const value = upstream.headers.get(name);
    if (value !== null) {
      out.set(name, name === "location" ? publicLocation(value, base) : value);
    }
  }
  const empty = request.method === "HEAD" || upstream.status === 204 || upstream.status === 304;
  return new Response(empty ? null : upstream.body, { status: upstream.status, headers: out });
}
