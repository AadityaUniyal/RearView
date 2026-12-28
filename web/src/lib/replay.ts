import type { Feature, FeatureCollection, Point } from "geojson";

/** Playing back where a route's buses were, from the replay endpoint. */

export type ReplayPoint = { time: string; latitude: number; longitude: number; bearing: number | null;
  tripId: string | null };
export type Replay = { city: string; routeId: string; from: string; to: string; truncated: boolean;
  vehicles: { vehicleId: string; points: ReplayPoint[] }[] };

/** A bus's points with their times read once, so each frame is a search and not a parse. */
export type Trail = { vehicleId: string; times: number[]; points: ReplayPoint[] };

/** How long a replay covers. The server allows up to three hours. */
export const WINDOW_HOURS = 2;

/** How many times faster than real time playback can run. */
export const SPEEDS = [10, 30, 60, 120] as const;

/**
 * The longest gap between two pings that is drawn as the bus moving between them. A longer gap means the feed
 * lost the bus, so it is not shown inventing a path it may not have taken.
 */
export const MAX_GAP_MS = 2 * 60_000;

export function trails(view: Replay): Trail[] {
  return view.vehicles.map((v) => ({ vehicleId: v.vehicleId, times: v.points.map((p) => Date.parse(p.time)),
    points: v.points }));
}

/** Where a bus was at a moment: on a ping, between two close pings, or nowhere it can be placed. */
export function positionAt(trail: Trail, t: number): { longitude: number; latitude: number } | null {
  const { times, points } = trail;
  if (times.length === 0 || t < times[0]! || t > times[times.length - 1]!) {
    return null;
  }
  // The last ping at or before t.
  let lo = 0;
  let hi = times.length - 1;
  while (lo < hi) {
    const mid = (lo + hi + 1) >> 1;
    if (times[mid]! <= t) {
      lo = mid;
    } else {
      hi = mid - 1;
    }
  }
  const a = points[lo]!;
  if (times[lo] === t || lo === times.length - 1) {
    return { longitude: a.longitude, latitude: a.latitude };
  }
  const gap = times[lo + 1]! - times[lo]!;
  if (gap > MAX_GAP_MS) {
    return null;
  }
  const b = points[lo + 1]!;
  const f = (t - times[lo]!) / gap;
  return { longitude: a.longitude + (b.longitude - a.longitude) * f, latitude: a.latitude + (b.latitude - a.latitude) * f };
}

export function busesAt(all: Trail[], t: number): FeatureCollection<Point, { vehicleId: string }> {
  const features: Feature<Point, { vehicleId: string }>[] = [];
  for (const trail of all) {
    const at = positionAt(trail, t);
    if (at) {
      features.push({ type: "Feature", geometry: { type: "Point", coordinates: [at.longitude, at.latitude] },
        properties: { vehicleId: trail.vehicleId } });
    }
  }
  return { type: "FeatureCollection", features };
}

/** The wall-clock fields of an instant in a time zone. */
function wallClock(ms: number, zone: string): { y: number; m: number; d: number; h: number; min: number; s: number } {
  const parts = new Intl.DateTimeFormat("en-GB", { timeZone: zone, hourCycle: "h23", year: "numeric",
    month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", second: "2-digit" }).formatToParts(ms);
  const get = (type: string) => Number(parts.find((p) => p.type === type)?.value);
  return { y: get("year"), m: get("month"), d: get("day"), h: get("hour"), min: get("minute"), s: get("second") };
}

/** How far a zone's clocks are ahead of UTC at an instant, in ms. */
function offsetAt(ms: number, zone: string): number {
  const w = wallClock(ms, zone);
  return Date.UTC(w.y, w.m - 1, w.d, w.h, w.min, w.s) - Math.floor(ms / 1000) * 1000;
}

/** The instant a city's clocks show a date ("2026-12-27") and hour. */
export function cityTime(date: string, hour: number, zone: string): number {
  const [y, m, d] = date.split("-").map(Number) as [number, number, number];
  const guess = Date.UTC(y, m - 1, d, hour);
  // Twice, so an hour next to a change of clocks settles on the offset in force then.
  const first = guess - offsetAt(guess, zone);
  return guess - offsetAt(first, zone);
}

/** The span to ask for: WINDOW_HOURS from the chosen hour of the chosen day, in the city's own time. */
export function windowFor(date: string, hour: number, zone: string): { from: string; to: string } {
  const from = cityTime(date, hour, zone);
  return { from: new Date(from).toISOString(), to: new Date(from + WINDOW_HOURS * 3_600_000).toISOString() };
}

/** Today in the city, as "2026-12-28". */
export function today(now: number, zone: string): string {
  const w = wallClock(now, zone);
  return new Date(Date.UTC(w.y, w.m - 1, w.d)).toISOString().slice(0, 10);
}

/** Yesterday in the city, as "2026-12-27": the last whole day, so a replay of it is complete. */
export function yesterday(now: number, zone: string): string {
  return new Date(Date.parse(today(now, zone)) - 86_400_000).toISOString().slice(0, 10);
}

export function isDate(text: string | null): text is string {
  return text !== null && /^\d{4}-\d{2}-\d{2}$/.test(text) && !Number.isNaN(Date.parse(text + "T00:00:00Z"));
}

/** "08:15:30" on the city's clocks. */
export function clock(ms: number, zone: string): string {
  const w = wallClock(ms, zone);
  return [w.h, w.min, w.s].map((n) => String(n).padStart(2, "0")).join(":");
}
