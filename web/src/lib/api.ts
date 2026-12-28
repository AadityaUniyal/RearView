/** Reading the RearView API from the browser, through this app's own /api. */

/** [west, south, east, north] in degrees. */
export type Bounds = [number, number, number, number];

export type City = {
  slug: string;
  name: string;
  timezone: string;
  routes: number;
  /** The area its routes' stops cover; null when its timetable places no stop. */
  bounds: { west: number; south: number; east: number; north: number } | null;
};

/** An answer the API refused or could not give, with a message fit to show. */
export class ApiError extends Error {
  constructor(readonly status: number, message: string) {
    super(message);
    this.name = "ApiError";
  }
}

/** What to tell someone when a request failed: the server's own words where it gave some. */
export function errorMessage(status: number, body: unknown): string {
  if (body && typeof body === "object" && "error" in body && typeof body.error === "string" && body.error) {
    return body.error;
  }
  if (status === 502 || status === 503 || status === 504) {
    return "the RearView server cannot be reached";
  }
  if (status === 404) {
    return "not found";
  }
  return `the server answered ${status}`;
}

export async function getJson<T>(path: string, init: RequestInit = {}, fetchImpl: typeof fetch = fetch): Promise<T> {
  if (!path.startsWith("/api/")) {
    throw new Error("API paths start with /api/");
  }
  let answer: Response;
  try {
    answer = await fetchImpl(path, { ...init, headers: { accept: "application/json", ...init.headers } });
  } catch (e) {
    if (e instanceof DOMException && e.name === "AbortError") {
      throw e;
    }
    throw new ApiError(0, "the RearView server cannot be reached");
  }
  const body: unknown = await answer.json().catch(() => null);
  if (!answer.ok) {
    throw new ApiError(answer.status, errorMessage(answer.status, body));
  }
  return body as T;
}

export async function cities(init?: RequestInit, fetchImpl?: typeof fetch): Promise<City[]> {
  return (await getJson<{ cities: City[] }>("/api/cities", init, fetchImpl)).cities;
}

/** One path segment, so a slug or id can never change which endpoint is asked. */
export function segment(value: string): string {
  return encodeURIComponent(value);
}
