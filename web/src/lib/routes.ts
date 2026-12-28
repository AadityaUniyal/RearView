import type { Feature, FeatureCollection, LineString, Point } from "geojson";
import type { Bounds, Direction, Route, Stop } from "./api";

/** How many routes the picker lists at once; a big city has thousands, and typing narrows them. */
export const LIST_LIMIT = 80;

function fold(text: string): string {
  return text.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase();
}

/**
 * Routes whose number or name contains what was typed. Routes whose number starts with it come first, so "5" puts
 * route 5 and 534 ahead of 105, and otherwise the server's order (numbers in number order) is kept.
 */
export function matchingRoutes(routes: Route[], query: string): Route[] {
  const q = fold(query.trim());
  if (!q) {
    return routes;
  }
  const starts: Route[] = [];
  const contains: Route[] = [];
  for (const route of routes) {
    const name = fold(route.name);
    if (name.startsWith(q)) {
      starts.push(route);
    } else if (name.includes(q) || fold(route.longName).includes(q) || fold(route.shortName).includes(q)) {
      contains.push(route);
    }
  }
  return starts.concat(contains);
}

/** The long name when it adds something to the name on the button. */
export function routeDetail(route: Route): string {
  return route.longName && route.longName !== route.name ? route.longName : "";
}

/** A direction as a person would name it: where it goes. */
export function directionName(direction: Direction, index: number): string {
  if (direction.headsign.trim()) {
    return `To ${direction.headsign.trim()}`;
  }
  const last = direction.stops.at(-1);
  if (last) {
    return `To ${last.name}`;
  }
  return direction.directionId === null ? `Way ${index + 1}` : `Direction ${direction.directionId}`;
}

/** Whether a stop has a place a map can show; the same rule the server uses for a city's area. */
export function placed(stop: Stop): boolean {
  const { latitude: lat, longitude: lon } = stop;
  return Number.isFinite(lat) && Number.isFinite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180
    && !(lat === 0 && lon === 0);
}

export function stopsBounds(stops: Stop[]): Bounds | null {
  const shown = stops.filter(placed);
  if (shown.length === 0) {
    return null;
  }
  const lons = shown.map((s) => s.longitude);
  const lats = shown.map((s) => s.latitude);
  return [Math.min(...lons), Math.min(...lats), Math.max(...lons), Math.max(...lats)];
}

/** The line through a direction's stops in order, skipping any without a place. */
export function routeLine(direction: Direction): FeatureCollection<LineString> {
  const coordinates = direction.stops.filter(placed).map((s) => [s.longitude, s.latitude]);
  const features: Feature<LineString>[] = coordinates.length >= 2
    ? [{ type: "Feature", geometry: { type: "LineString", coordinates }, properties: {} }]
    : [];
  return { type: "FeatureCollection", features };
}

export type StopPoint = { id: string; name: string; selected: boolean };

export function stopPoints(direction: Direction, selected: string | null): FeatureCollection<Point, StopPoint> {
  const features: Feature<Point, StopPoint>[] = direction.stops.filter(placed).map((s) => ({
    type: "Feature",
    geometry: { type: "Point", coordinates: [s.longitude, s.latitude] },
    properties: { id: s.id, name: s.name, selected: s.id === selected },
  }));
  return { type: "FeatureCollection", features };
}

/**
 * Which direction to show: the one holding the chosen stop if it is in only one, else the asked-for one, else the
 * first.
 */
export function directionIndex(directions: Direction[], asked: number, stop: string | null): number {
  const holding = stop === null ? [] : directions.flatMap((d, i) => (d.stops.some((s) => s.id === stop) ? [i] : []));
  if (holding.length > 0 && !holding.includes(asked)) {
    return holding[0]!;
  }
  return asked >= 0 && asked < directions.length ? asked : 0;
}
