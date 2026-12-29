"use client";

import type { GeoJSONSource, Map as MapLibreMap } from "maplibre-gl";
import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";
import {
  ApiError, cities as loadCities, directions as loadDirections, routes as loadRoutes, type Direction, type Route,
  type City,
} from "../lib/api";
import { directionIndex, directionName, routeDetail, routeLine, stopPoints, stopsBounds } from "../lib/routes";
import LiveLayer from "./LiveLayer";
import CityCredit from "./CityCredit";
import MapView from "./MapView";
import WaitHeatmap from "./WaitHeatmap";

type State =
  | { kind: "loading" }
  | { kind: "failed"; message: string }
  | { kind: "missing" }
  | { kind: "ready"; route: Route; directions: Direction[]; zone: string; place: City | null };

/** One route: its stops in each direction, on the map and as a list, with one stop chosen. */
export default function RouteView({ city, routeId }: { city: string; routeId: string }) {
  const router = useRouter();
  const pathname = usePathname();
  const search = useSearchParams();
  const [state, setState] = useState<State>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);
  const map = useRef<MapLibreMap | null>(null);
  const [shownMap, setShownMap] = useState<MapLibreMap | null>(null);

  useEffect(() => {
    const abort = new AbortController();
    setState({ kind: "loading" });
    Promise.all([loadRoutes(city, { signal: abort.signal }), loadDirections(city, routeId, { signal: abort.signal }),
      loadCities({ signal: abort.signal })])
      .then(([all, directions, places]) => {
        const route = all.find((r) => r.id === routeId);
        const place = places.find((c) => c.slug === city) ?? null;
        const zone = place?.timezone ?? "UTC";
        setState(route ? { kind: "ready", route, directions, zone, place } : { kind: "missing" });
      })
      .catch((e: unknown) => {
        if (abort.signal.aborted) {
          return;
        }
        if (e instanceof ApiError && e.status === 404) {
          setState({ kind: "missing" });
        } else {
          setState({ kind: "failed", message: e instanceof ApiError ? e.message : "the route could not be loaded" });
        }
      });
    return () => abort.abort();
  }, [city, routeId, attempt]);

  const stop = search.get("stop");
  const asked = Number.parseInt(search.get("way") ?? "0", 10);
  const ready = state.kind === "ready" ? state : null;
  const way = ready ? directionIndex(ready.directions, Number.isNaN(asked) ? 0 : asked, stop) : 0;
  const direction = ready?.directions[way] ?? null;
  const chosen = direction?.stops.find((s) => s.id === stop) ?? null;

  /** A link to this page with another direction or stop, kept in the address so it can be shared. */
  const hrefFor = useCallback((nextWay: number, nextStop: string | null) => {
    const params = new URLSearchParams();
    if (nextWay !== 0) {
      params.set("way", String(nextWay));
    }
    if (nextStop) {
      params.set("stop", nextStop);
    }
    const query = params.toString();
    return query ? `${pathname}?${query}` : pathname;
  }, [pathname]);

  // What the map draws, read when it finishes loading and whenever the choice changes.
  const drawn = useRef({ line: routeLine({ directionId: null, headsign: "", stops: [] }), points: stopPoints(
    { directionId: null, headsign: "", stops: [] }, null) });
  if (direction) {
    drawn.current = { line: routeLine(direction), points: stopPoints(direction, chosen?.id ?? null) };
  }
  useEffect(() => {
    map.current?.getSource<GeoJSONSource>("route-line")?.setData(drawn.current.line);
    map.current?.getSource<GeoJSONSource>("route-stops")?.setData(drawn.current.points);
  });

  const choose = useRef((id: string) => router.replace(hrefFor(way, id), { scroll: false }));
  choose.current = (id: string) => router.replace(hrefFor(way, id), { scroll: false });

  const onReady = useCallback((m: MapLibreMap) => {
    map.current = m;
    m.addSource("route-line", { type: "geojson", data: drawn.current.line });
    m.addSource("route-stops", { type: "geojson", data: drawn.current.points });
    m.addLayer({
      id: "route-line",
      type: "line",
      source: "route-line",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: { "line-color": "#14213d", "line-width": 4, "line-opacity": 0.8 },
    });
    m.addLayer({
      id: "route-stops",
      type: "circle",
      source: "route-stops",
      paint: {
        "circle-radius": ["case", ["get", "selected"], 9, 5],
        "circle-color": ["case", ["get", "selected"], "#e07a1f", "#ffffff"],
        "circle-stroke-color": "#14213d",
        "circle-stroke-width": 2,
      },
    });
    m.on("click", "route-stops", (e) => {
      const id = e.features?.[0]?.properties?.id;
      if (typeof id === "string") {
        choose.current(id);
      }
    });
    m.on("mouseenter", "route-stops", () => (m.getCanvas().style.cursor = "pointer"));
    m.on("mouseleave", "route-stops", () => (m.getCanvas().style.cursor = ""));
    setShownMap(m);
  }, []);

  const cityHref = `/city/${encodeURIComponent(city)}`;
  return (
    <div className="map-page">
      <MapView panel label={ready ? `Map of route ${ready.route.name}` : "Map"} onReady={onReady}
        bounds={(direction && stopsBounds(direction.stops)) ?? undefined} />
      <aside className="panel" aria-live="polite">
        <Link href={cityHref} className="back">
          All routes
        </Link>
        {state.kind === "loading" && <p className="muted">Loading the route…</p>}
        {state.kind === "failed" && (
          <div className="problem" role="alert">
            <p>This route could not be loaded: {state.message}.</p>
            <button type="button" onClick={() => setAttempt((n) => n + 1)}>
              Try again
            </button>
          </div>
        )}
        {state.kind === "missing" && (
          <>
            <h1>No such route</h1>
            <p className="muted">This city&apos;s timetable has no route “{routeId}”. It may have changed.</p>
          </>
        )}
        {ready && (
          <>
            <h1>Route {ready.route.name}</h1>
            {routeDetail(ready.route) && <p className="muted">{routeDetail(ready.route)}</p>}
            <LiveLayer map={shownMap} city={city} routeId={routeId} zone={ready.zone} />
            <p>
              <Link href={`${pathname}/replay`} className="action">
                Replay its buses
              </Link>
            </p>
            {ready.directions.length === 0 && <p className="muted">No trip in the timetable runs this route.</p>}
            {ready.directions.length > 1 && (
              <div className="ways" role="group" aria-label="Direction">
                {ready.directions.map((d, i) => (
                  <Link key={i} href={hrefFor(i, null)} replace scroll={false} className="way"
                    aria-current={i === way ? "true" : undefined}>
                    {directionName(d, i)}
                  </Link>
                ))}
              </div>
            )}
            {direction && ready.directions.length === 1 && <p className="muted">{directionName(direction, 0)}</p>}
            {direction && (
              <>
                <h2>{chosen ? chosen.name : "Pick a stop"}</h2>
                {!chosen && <p className="muted small">Choose where you would wait, here or on the map.</p>}
                {chosen && (
                  <WaitHeatmap city={city} routeId={routeId} stopId={chosen.id} directionId={direction.directionId} />
                )}
                {chosen && <h2>Other stops</h2>}
                <ol className="stops">
                  {direction.stops.map((s) => (
                    <li key={s.id}>
                      <Link href={hrefFor(way, s.id)} replace scroll={false}
                        aria-current={s.id === chosen?.id ? "true" : undefined}>
                        {s.name}
                      </Link>
                    </li>
                  ))}
                </ol>
              </>
            )}
          </>
        )}
        {state.kind === "ready" && state.place && (
          <CityCredit publisher={state.place.publisher} licenceNote={state.place.licenceNote} />
        )}
      </aside>
    </div>
  );
}
