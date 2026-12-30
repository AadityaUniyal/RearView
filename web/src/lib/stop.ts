/** A stop's usual waits: every route there, for one hour of a weekday or of a weekend. */

import { WEEKDAYS, type Weekday } from "./reliability";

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

/**
 * A route at the stop in one direction, with the average wait of the chosen hours, every headway pooled by the
 * server; null when no two buses were seen in them.
 */
export type WaitLine = {
  directionId: number | null;
  headsign: string;
  averageWaitSeconds: number | null;
  hours: number;
  arrivals: number;
};

/** The server's answer for one stop, one hour and one day type: every route, each direction a line. */
export type StopWaits = {
  city: string;
  stopId: string;
  timezone: string;
  hour: number;
  day: DayType;
  weeks: number;
  from: string | null;
  to: string | null;
  routes: { id: string; name: string; lines: WaitLine[] }[];
};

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

/** The line at a stop with the shortest usual wait, which is the bus to catch if any will do. */
export type Soonest = { routeName: string; headsign: string; averageWaitSeconds: number };

/** The shortest usual wait among every route and direction at the stop; null when none was measured. */
export function soonest(waits: StopWaits): Soonest | null {
  let best: Soonest | null = null;
  for (const route of waits.routes) {
    for (const line of route.lines) {
      if (line.averageWaitSeconds !== null && (best === null || line.averageWaitSeconds < best.averageWaitSeconds)) {
        best = { routeName: route.name, headsign: line.headsign, averageWaitSeconds: line.averageWaitSeconds };
      }
    }
  }
  return best;
}
