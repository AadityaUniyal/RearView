import type { Feature, FeatureCollection, Point } from "geojson";
import type { Bounds, City } from "./api";

export function boundsOf(city: City): Bounds | null {
  const b = city.bounds;
  return b ? [b.west, b.south, b.east, b.north] : null;
}

export function centreOf(city: City): [number, number] | null {
  const b = city.bounds;
  return b ? [(b.west + b.east) / 2, (b.south + b.north) / 2] : null;
}

/** Letters only, lower case, without accents, so "Bengaluru", "bengaluru" and "BENGALŪRU" match. */
function fold(text: string): string {
  return text.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase();
}

/** The cities whose name or short name contains what was typed; all of them for an empty query. */
export function matching(cities: City[], query: string): City[] {
  const q = fold(query.trim());
  if (!q) {
    return cities;
  }
  return cities.filter((city) => fold(city.name).includes(q) || city.slug.includes(q));
}

type CityPoint = { slug: string; name: string };

/** A point per city that has a place, for the map. */
export function cityPoints(cities: City[]): FeatureCollection<Point, CityPoint> {
  const features: Feature<Point, CityPoint>[] = [];
  for (const city of cities) {
    const centre = centreOf(city);
    if (centre) {
      features.push({ type: "Feature", geometry: { type: "Point", coordinates: centre },
        properties: { slug: city.slug, name: city.name } });
    }
  }
  return { type: "FeatureCollection", features };
}

export function routeCount(n: number): string {
  return n === 1 ? "1 route" : `${n.toLocaleString("en-IN")} routes`;
}

/** What a city's pages say about its data: the publisher's credit, then that RearView is unofficial. */
export function creditLines(publisher: string, licenceNote: string): { credit: string | null; unofficial: string } {
  const who = publisher.trim();
  const note = licenceNote.trim();
  const credit = who ? `Bus data from ${who}.${note ? ` ${note}` : ""}` : note || null;
  return {
    credit,
    unofficial: who
      ? `RearView is an independent, unofficial project. It is not run by or for ${who} or any transport authority.`
      : "RearView is an independent, unofficial project, not run by or for any transport authority.",
  };
}
