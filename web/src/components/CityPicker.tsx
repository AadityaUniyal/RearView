"use client";

import type { GeoJSONSource, Map as MapLibreMap } from "maplibre-gl";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";
import { ApiError, cities as loadCities, type Bounds, type City } from "../lib/api";
import { boundsOf, cityPoints, matching, routeCount } from "../lib/cities";
import MapView from "./MapView";
import InstallApp from "./InstallApp";
import MyStops from "./MyStops";

type State = { kind: "loading" } | { kind: "failed"; message: string } | { kind: "ready"; cities: City[] };

/** The home page: every city RearView serves, as a list and as points on a map of India. */
export default function CityPicker() {
  const router = useRouter();
  const [state, setState] = useState<State>({ kind: "loading" });
  const [query, setQuery] = useState("");
  const [focus, setFocus] = useState<Bounds | undefined>(undefined);
  const map = useRef<MapLibreMap | null>(null);

  const load = useCallback((signal?: AbortSignal) => {
    setState({ kind: "loading" });
    loadCities({ signal })
      .then((list) => setState({ kind: "ready", cities: list }))
      .catch((e: unknown) => {
        if (signal?.aborted) {
          return;
        }
        setState({ kind: "failed", message: e instanceof ApiError ? e.message : "the cities could not be loaded" });
      });
  }, []);

  useEffect(() => {
    const abort = new AbortController();
    load(abort.signal);
    return () => abort.abort();
  }, [load]);

  const shown = state.kind === "ready" ? matching(state.cities, query) : [];
  // Read when the map finishes loading, which can be before or after the cities arrive.
  const points = useRef(cityPoints(shown));
  points.current = cityPoints(shown);

  // The points follow the list, so typing a name also narrows the map.
  useEffect(() => {
    map.current?.getSource<GeoJSONSource>("cities")?.setData(points.current);
  });

  const onReady = useCallback((m: MapLibreMap) => {
    map.current = m;
    m.addSource("cities", { type: "geojson", data: points.current });
    m.addLayer({
      id: "cities",
      type: "circle",
      source: "cities",
      paint: {
        "circle-radius": 8,
        "circle-color": "#e07a1f",
        "circle-stroke-color": "#ffffff",
        "circle-stroke-width": 2,
      },
    });
    m.addLayer({
      id: "city-names",
      type: "symbol",
      source: "cities",
      // Noto Sans is the font OpenFreeMap serves; with another style MapLibre draws the names with a local font.
      layout: {
        "text-field": ["get", "name"],
        "text-font": ["Noto Sans Bold"],
        "text-offset": [0, 1.3],
        "text-anchor": "top",
        "text-size": 13,
      },
      paint: { "text-color": "#14213d", "text-halo-color": "#ffffff", "text-halo-width": 1.5 },
    });
    m.on("click", "cities", (e) => {
      const slug = e.features?.[0]?.properties?.slug;
      if (typeof slug === "string") {
        router.push(`/city/${encodeURIComponent(slug)}`);
      }
    });
    m.on("mouseenter", "cities", () => (m.getCanvas().style.cursor = "pointer"));
    m.on("mouseleave", "cities", () => (m.getCanvas().style.cursor = ""));
  }, [router]);

  return (
    <div className="map-page">
      <MapView panel label="Cities on a map of India" bounds={focus} onReady={onReady} />
      <aside className="panel" aria-labelledby="pick-a-city">
        <h1 id="pick-a-city">Pick a city</h1>
        <p className="lead">How long people have waited for its buses, stop by stop and hour by hour.</p>
        {state.kind === "loading" && <p className="muted">Loading cities…</p>}
        {state.kind === "failed" && (
          <div className="problem" role="alert">
            <p>Cities could not be loaded: {state.message}.</p>
            <button type="button" onClick={() => load()}>
              Try again
            </button>
          </div>
        )}
        {state.kind === "failed" && (
          // With no signal the saved stops still show their last figures.
          <MyStops cities={null} />
        )}
        {state.kind === "ready" && state.cities.length === 0 && (
          <p className="muted">No city yet. Each city appears once an admin adds its bus feed.</p>
        )}
        {state.kind === "ready" && state.cities.length > 0 && (
          <>
            <MyStops cities={state.cities} />
            <InstallApp />
            <label className="search">
              <span>Find a city</span>
              <input type="search" value={query} onChange={(e) => setQuery(e.target.value)}
                placeholder="Delhi, Pune, …" autoComplete="off" />
            </label>
            {shown.length === 0 ? (
              <p className="muted">No city matches “{query.trim()}”.</p>
            ) : (
              <ul className="choices">
                {shown.map((city) => (
                  <li key={city.slug}>
                    <Link href={`/city/${encodeURIComponent(city.slug)}`}
                      onMouseEnter={() => setFocus(boundsOf(city) ?? undefined)}
                      onFocus={() => setFocus(boundsOf(city) ?? undefined)}>
                      <span className="choice-name">{city.name}</span>
                      <span className="choice-detail">{routeCount(city.routes)}</span>
                    </Link>
                  </li>
                ))}
              </ul>
            )}
          </>
        )}
        <footer className="credit">
          <p>
            RearView is an independent, unofficial project, not run by or for any transport authority. Each
            city&apos;s pages credit who publishes its data.
          </p>
        </footer>
      </aside>
    </div>
  );
}
