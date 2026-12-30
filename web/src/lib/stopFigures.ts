import type { DayType, Soonest } from "./stop";

/**
 * The last figure fetched for each saved stop, kept in this browser beside the saved stops, so "My stops" can
 * still show something with no signal, and say when it was fetched. Nothing here is sent anywhere.
 */
export type Figure = {
  soonest: Soonest | null;
  /** The hour of the day (0 to 23, on the city's clocks) and the kind of day the figure is for. */
  hour: number;
  day: DayType;
  /** When it was fetched, in milliseconds since 1970. */
  fetchedAt: number;
};

const STORAGE_KEY = "rearview.stopFigures";

type Store = Pick<Storage, "getItem" | "setItem">;

function isSoonest(value: unknown): value is Soonest {
  return typeof value === "object" && value !== null && "routeName" in value && "headsign" in value
    && "averageWaitSeconds" in value && typeof value.routeName === "string" && typeof value.headsign === "string"
    && typeof value.averageWaitSeconds === "number" && Number.isFinite(value.averageWaitSeconds);
}

function isFigure(value: unknown): value is Figure {
  return typeof value === "object" && value !== null && "soonest" in value && "hour" in value && "day" in value
    && "fetchedAt" in value && (value.soonest === null || isSoonest(value.soonest))
    && Number.isInteger(value.hour) && (value.hour as number) >= 0 && (value.hour as number) <= 23
    && (value.day === "weekday" || value.day === "weekend")
    && typeof value.fetchedAt === "number" && Number.isFinite(value.fetchedAt);
}

/** Every kept figure by its stop's key; whatever cannot be read is left out. */
export function recallFigures(store: Store): Record<string, Figure> {
  try {
    const value: unknown = JSON.parse(store.getItem(STORAGE_KEY) ?? "{}");
    if (typeof value !== "object" || value === null || Array.isArray(value)) return {};
    return Object.fromEntries(Object.entries(value).filter(([, figure]) => isFigure(figure)));
  } catch {
    return {};
  }
}

/**
 * Keeps a stop's newest figure, and forgets those of stops no longer in `keep`, so the store never outgrows the
 * saved list. A browser that refuses to store simply keeps nothing.
 */
export function rememberFigure(store: Store, key: string, figure: Figure, keep: readonly string[]): void {
  const kept = recallFigures(store);
  kept[key] = figure;
  const wanted = new Set(keep);
  try {
    store.setItem(STORAGE_KEY, JSON.stringify(Object.fromEntries(Object.entries(kept).filter(([k]) => wanted.has(k)))));
  } catch {
    // Not kept; see above.
  }
}

/** "16:40" when fetched today, else "30 Dec, 16:40": on this device's clock, which is the one its owner reads. */
export function fetchedLabel(fetchedAt: number, now: number, timeZone?: string): string {
  const day = (ms: number) => new Date(ms).toLocaleDateString("en-IN", { timeZone });
  const time = new Date(fetchedAt).toLocaleTimeString("en-IN", { timeZone, hour: "2-digit", minute: "2-digit", hour12: false });
  if (day(fetchedAt) === day(now)) return time;
  const date = new Date(fetchedAt).toLocaleDateString("en-IN", { timeZone, day: "numeric", month: "short" });
  return `${date}, ${time}`;
}
