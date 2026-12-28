import type { Feature, FeatureCollection, Point } from "geojson";

/** Where buses are now, from the live endpoint: context on the map, never part of the figures. */

export type LiveVehicle = { vehicleId: string; time: string; ageSeconds: number; latitude: number; longitude: number;
  bearing: number | null; speed: number | null; routeId: string | null; tripId: string | null };
export type Live = { city: string; at: string; maxAgeSeconds: number; routeId: string | null;
  vehicles: LiveVehicle[] };

/** How often the map asks again while the page is in view. Feeds update every 10 to 30 seconds. */
export const REFRESH_MS = 15_000;

/** Past this a position is shown faded: the bus may have moved on a good way since. */
export const FRESH_SECONDS = 90;

export type LiveBus = { vehicleId: string; routeId: string; fresh: boolean };

export function liveBuses(view: Live): FeatureCollection<Point, LiveBus> {
  const features: Feature<Point, LiveBus>[] = [];
  for (const v of view.vehicles) {
    if (!Number.isFinite(v.latitude) || !Number.isFinite(v.longitude) || (v.latitude === 0 && v.longitude === 0)) {
      continue;
    }
    features.push({ type: "Feature", geometry: { type: "Point", coordinates: [v.longitude, v.latitude] },
      properties: { vehicleId: v.vehicleId, routeId: v.routeId ?? "", fresh: v.ageSeconds <= FRESH_SECONDS } });
  }
  return { type: "FeatureCollection", features };
}

export function noBuses(): FeatureCollection<Point, LiveBus> {
  return { type: "FeatureCollection", features: [] };
}

/** "12 buses in the last 5 minutes", for the panel. */
export function liveSummary(view: Live): string {
  const n = view.vehicles.length;
  const minutes = Math.round(view.maxAgeSeconds / 60);
  const span = `in the last ${minutes} ${minutes === 1 ? "minute" : "minutes"}`;
  return n === 0 ? `No bus reported its position ${span}` : `${n.toLocaleString("en-IN")} ${n === 1 ? "bus" : "buses"} ${span}`;
}
