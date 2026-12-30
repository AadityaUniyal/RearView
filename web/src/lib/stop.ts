/** A stop's usual waits: every route there, for one hour of a weekday or of a weekend. */

import { WEEKDAYS, type Cell, type Reliability, type Weekday } from "./reliability";

export type DayType = "weekday" | "weekend";

export function dayTypeOf(weekday: Weekday): DayType {
  return weekday === "SATURDAY" || weekday === "SUNDAY" ? "weekend" : "weekday";
}

/** The day, hour and minute on the city's clocks at an instant. */
export function cityClock(ms: number, zone: string): { weekday: Weekday; hour: number; minute: number } {
  const parts = new Intl.DateTimeFormat("en-GB", { timeZone: zone, hourCycle: "h23", weekday: "long",
    hour: "2-digit", minute: "2-digit" }).formatToParts(new Date(ms));
  const part = (type: string) => parts.find((p) => p.type === type)?.value ?? "";
  const weekday = part("weekday").toUpperCase() as Weekday;
  return { weekday: WEEKDAYS.includes(weekday) ? weekday : "MONDAY", hour: Number(part("hour")),
    minute: Number(part("minute")) };
}

export type UsualWait = { seconds: number; hours: number };

/**
 * The usual wait in one hour across the days of one type, from the cells of one direction. Each cell's average
 * counts as many times as it has hours measured, so a weekday with four weeks of data outweighs one with a single
 * week. That is close to, but not quite, pooling every wait: an hour with more buses counts the same as one with
 * fewer. Null when no such hour has a wait measured.
 */
export function usualWait(cells: Cell[], hour: number, dayType: DayType): UsualWait | null {
  let weighted = 0;
  let hours = 0;
  for (const cell of cells) {
    if (cell.hour !== hour || dayTypeOf(cell.weekday) !== dayType || cell.averageWaitSeconds === null
        || cell.hours <= 0) {
      continue;
    }
    weighted += cell.averageWaitSeconds * cell.hours;
    hours += cell.hours;
  }
  return hours === 0 ? null : { seconds: weighted / hours, hours };
}

export type Heading = { directionId: number | null; headsign: string };

export type StopRoute = {
  id: string;
  name: string;
  shortName: string;
  longName: string;
  type: number;
  /** The directions whose usual stops include this one; empty when only uncommon trips call here. */
  headings: Heading[];
};

export type StopRoutes = {
  city: string;
  stop: { id: string; name: string; latitude: number; longitude: number };
  routes: StopRoute[];
};

/** One line of the stop page: a route in one direction, and its usual wait. */
export type WaitLine = { directionId: number | null; headsign: string; wait: UsualWait | null };

/**
 * A route's lines at the stop. Directions come from the timetable's headings; when it has none for this stop,
 * from whatever directions the measured figures hold, named only by the route.
 */
export function waitLines(route: StopRoute, view: Reliability, hour: number, dayType: DayType): WaitLine[] {
  const cellsOf = (id: number | null) => view.directions.find((d) => d.directionId === id)?.cells ?? [];
  if (route.headings.length > 0) {
    return route.headings.map((h) => ({ directionId: h.directionId, headsign: h.headsign,
      wait: usualWait(cellsOf(h.directionId), hour, dayType) }));
  }
  return view.directions.map((d) => ({ directionId: d.directionId, headsign: "",
    wait: usualWait(d.cells, hour, dayType) }));
}

/** Runs {@code task} on every item, at most {@code size} at a time, and gives the results in the items' order. */
export async function inBatches<T, R>(items: T[], size: number, task: (item: T) => Promise<R>): Promise<R[]> {
  const results: R[] = new Array(items.length);
  let next = 0;
  const worker = async () => {
    while (next < items.length) {
      const index = next++;
      results[index] = await task(items[index]!);
    }
  };
  await Promise.all(Array.from({ length: Math.min(size, items.length) }, worker));
  return results;
}

/** When the commuter means to arrive: a time on the city's clocks, on a weekday or at a weekend. */
export type Arrival = { hour: number; minute: number; dayType: DayType };

/**
 * The arrival a stop page's address asks for, from {@code ?at=08:40&day=weekday}; null when it asks for none or
 * for one that cannot be, so the page falls back to now.
 */
export function parseArrival(at: string | null, day: string | null): Arrival | null {
  const match = /^([01]\d|2[0-3]):([0-5]\d)$/.exec(at ?? "");
  if (!match || (day !== "weekday" && day !== "weekend")) {
    return null;
  }
  return { hour: Number(match[1]), minute: Number(match[2]), dayType: day };
}

/** The address query for an arrival, the inverse of {@link parseArrival}. */
export function arrivalQuery(arrival: Arrival): string {
  const pad = (n: number) => String(n).padStart(2, "0");
  return new URLSearchParams({ at: `${pad(arrival.hour)}:${pad(arrival.minute)}`, day: arrival.dayType }).toString();
}

/** "08:40" as a person reads it on the stop page. */
export function clockTime(arrival: Arrival): string {
  return `${String(arrival.hour).padStart(2, "0")}:${String(arrival.minute).padStart(2, "0")}`;
}
