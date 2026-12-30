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
  /** Who publishes its data, credited on its pages; empty when there is no one. */
  publisher: string;
  /** What the publisher's licence asks its pages to say. */
  licenceNote: string;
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

export type Route = {
  id: string;
  /** What to put on a button: the short name, else the long name, else the id. */
  name: string;
  shortName: string;
  longName: string;
  type: number;
};

export type Stop = { id: string; name: string; latitude: number; longitude: number };

/** One way along a route, its stops in order. directionId is null where the timetable gives none. */
export type Direction = { directionId: number | null; headsign: string; stops: Stop[] };

export async function routes(city: string, init?: RequestInit, fetchImpl?: typeof fetch): Promise<Route[]> {
  return (await getJson<{ routes: Route[] }>(`/api/cities/${segment(city)}/routes`, init, fetchImpl)).routes;
}

export async function directions(city: string, route: string, init?: RequestInit, fetchImpl?: typeof fetch):
    Promise<Direction[]> {
  const path = `/api/cities/${segment(city)}/routes/${segment(route)}/stops`;
  return (await getJson<{ directions: Direction[] }>(path, init, fetchImpl)).directions;
}

/**
 * A path segment from the address as the id it stands for. Next.js hands pages their segments still percent-
 * encoded, so a route id such as "night bus" arrives as "night%20bus". A segment that is not valid encoding is
 * taken as it is.
 */
export function fromSegment(value: string): string {
  try {
    return decodeURIComponent(value);
  } catch {
    return value;
  }
}

/** Stops whose names match what was typed: how many matched, and the best {@code limit} of them. */
export type StopMatches = { total: number; stops: Stop[] };

export async function searchStops(city: string, query: string, limit: number, init?: RequestInit,
    fetchImpl?: typeof fetch): Promise<StopMatches> {
  const params = new URLSearchParams({ q: query, limit: String(limit) });
  const answer = await getJson<StopMatches>(`/api/cities/${segment(city)}/stops?${params}`, init, fetchImpl);
  return { total: answer.total, stops: answer.stops };
}

/** The stop, and every route that calls there with the directions it heads in. */
export async function stopRoutes(city: string, stop: string, init?: RequestInit, fetchImpl?: typeof fetch):
    Promise<import("./stop").StopRoutes> {
  return getJson(`/api/cities/${segment(city)}/stops/${segment(stop)}/routes`, init, fetchImpl);
}

/** Every route's usual wait at a stop in one hour of a weekday or a weekend, in one small answer. */
export async function stopWaits(city: string, stop: string, hour: number, day: import("./stop").DayType,
    weeks: number, init?: RequestInit, fetchImpl?: typeof fetch): Promise<import("./stop").StopWaits> {
  const query = new URLSearchParams({ hour: String(hour), day, weeks: String(weeks) });
  return getJson(`/api/cities/${segment(city)}/stops/${segment(stop)}/waits?${query}`, init, fetchImpl);
}

export async function reliability(city: string, route: string, stop: string, weeks: number, init?: RequestInit,
    fetchImpl?: typeof fetch): Promise<import("./reliability").Reliability> {
  const path = `/api/cities/${segment(city)}/routes/${segment(route)}/stops/${segment(stop)}/reliability?weeks=${weeks}`;
  return getJson(path, init, fetchImpl);
}

export async function replay(city: string, route: string, from: string, to: string, init?: RequestInit,
    fetchImpl?: typeof fetch): Promise<import("./replay").Replay> {
  const query = new URLSearchParams({ from, to }).toString();
  return getJson(`/api/cities/${segment(city)}/routes/${segment(route)}/replay?${query}`, init, fetchImpl);
}

export async function live(city: string, route: string | null, init?: RequestInit, fetchImpl?: typeof fetch):
    Promise<import("./live").Live> {
  const query = route === null ? "" : `?${new URLSearchParams({ route })}`;
  return getJson(`/api/cities/${segment(city)}/live${query}`, init, fetchImpl);
}

/** Sediment's counters; a 404 means the server keeps its data in memory. */
export async function engineStats(init?: RequestInit, fetchImpl?: typeof fetch):
    Promise<import("./engine").EngineStats> {
  return getJson("/api/engine/stats", init, fetchImpl);
}
