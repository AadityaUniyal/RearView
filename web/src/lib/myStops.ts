/**
 * "My stops": the stops a commuter has saved, kept in this browser's localStorage and nowhere else. Nothing about
 * them is sent to the server, and there is no account: clearing the browser's data forgets them.
 */

export type SavedStop = { city: string; stopId: string; name: string };

/** Enough for every stop a person uses in a week, and small enough to read at a glance. */
export const MAX_SAVED = 20;

const STORAGE_KEY = "rearview.myStops";

type Store = Pick<Storage, "getItem" | "setItem">;

function isSavedStop(value: unknown): value is SavedStop {
  return typeof value === "object" && value !== null && "city" in value && "stopId" in value && "name" in value
    && typeof value.city === "string" && typeof value.stopId === "string" && typeof value.name === "string"
    && value.city !== "" && value.stopId !== "";
}

/** The saved stops, most recently saved first; an empty list when nothing is saved or what is kept is unreadable. */
export function loadStops(store: Store): SavedStop[] {
  try {
    const value: unknown = JSON.parse(store.getItem(STORAGE_KEY) ?? "[]");
    return Array.isArray(value) ? value.filter(isSavedStop).slice(0, MAX_SAVED) : [];
  } catch {
    return [];
  }
}

export function isSaved(stops: SavedStop[], city: string, stopId: string): boolean {
  return stops.some((s) => s.city === city && s.stopId === stopId);
}

/**
 * Saves a stop at the front of the list, or forgets it if it is already saved, and returns the new list. Past
 * {@link MAX_SAVED}, the stop saved longest ago is dropped. A browser that refuses to store (private modes, a full
 * quota) still gets the new list for this page; it is simply not kept.
 */
export function toggleStop(store: Store, stop: SavedStop): SavedStop[] {
  const current = loadStops(store);
  const next = isSaved(current, stop.city, stop.stopId)
    ? current.filter((s) => !(s.city === stop.city && s.stopId === stop.stopId))
    : [stop, ...current].slice(0, MAX_SAVED);
  try {
    store.setItem(STORAGE_KEY, JSON.stringify(next));
  } catch {
    // Not kept; see above.
  }
  return next;
}
