"use client";

import type { GeoJSONSource, Map as MapLibreMap } from "maplibre-gl";
import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";
import {
  ApiError, cities as loadCities, directions as loadDirections, replay as loadReplay, routes as loadRoutes,
  type Direction, type Route,
  type City,
} from "../lib/api";
import {
  busesAt, clock, isDate, SPEEDS, today, trails as toTrails, WINDOW_HOURS, windowFor, yesterday, type Trail,
} from "../lib/replay";
import { routeLine, stopsBounds } from "../lib/routes";
import CityCredit from "./CityCredit";
import MapView from "./MapView";

type Setup = { route: Route; directions: Direction[]; zone: string; place: City };
type Loaded = { from: number; to: number; trails: Trail[]; truncated: boolean };

const HOURS = Array.from({ length: 24 - WINDOW_HOURS + 1 }, (_, h) => h);

/** A route's buses played back over two hours of a chosen day, on a time slider. */
export default function ReplayView({ city, routeId }: { city: string; routeId: string }) {
  const router = useRouter();
  const pathname = usePathname();
  const search = useSearchParams();
  const [setup, setSetup] = useState<Setup | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  const [loading, setLoading] = useState(false);
  const [playing, setPlaying] = useState(false);
  const [speed, setSpeed] = useState<number>(60);
  const [shownTime, setShownTime] = useState(0);
  const [onRoad, setOnRoad] = useState(0);
  const now = useRef(0);
  const map = useRef<MapLibreMap | null>(null);

  // The route, its stops and the city's time zone, once.
  useEffect(() => {
    const abort = new AbortController();
    Promise.all([loadCities({ signal: abort.signal }), loadRoutes(city, { signal: abort.signal }),
      loadDirections(city, routeId, { signal: abort.signal })])
      .then(([all, routes, directions]) => {
        const here = all.find((c) => c.slug === city);
        const route = routes.find((r) => r.id === routeId);
        if (!here || !route) {
          setProblem("This route is not served any more.");
          return;
        }
        setSetup({ route, directions, zone: here.timezone, place: here });
      })
      .catch((e: unknown) => {
        if (!abort.signal.aborted) {
          setProblem(`The route could not be loaded: ${e instanceof ApiError ? e.message : "try again"}.`);
        }
      });
    return () => abort.abort();
  }, [city, routeId]);

  const zone = setup?.zone ?? "UTC";
  const askedDate = search.get("date");
  const date = isDate(askedDate) ? askedDate : setup ? yesterday(Date.now(), zone) : null;
  const askedHour = Number.parseInt(search.get("hour") ?? "8", 10);
  const hour = HOURS.includes(askedHour) ? askedHour : 8;

  // The buses for the chosen day and hours.
  useEffect(() => {
    if (!setup || !date) {
      return;
    }
    const abort = new AbortController();
    const span = windowFor(date, hour, setup.zone);
    setLoading(true);
    setPlaying(false);
    setLoaded(null);
    loadReplay(city, routeId, span.from, span.to, { signal: abort.signal })
      .then((view) => {
        const from = Date.parse(view.from);
        setLoaded({ from, to: Date.parse(view.to), trails: toTrails(view), truncated: view.truncated });
        now.current = from;
        setShownTime(from);
        setProblem(null);
      })
      .catch((e: unknown) => {
        if (!abort.signal.aborted) {
          setProblem(`The buses could not be loaded: ${e instanceof ApiError ? e.message : "try again"}.`);
        }
      })
      .finally(() => {
        if (!abort.signal.aborted) {
          setLoading(false);
        }
      });
    return () => abort.abort();
  }, [city, routeId, setup, date, hour]);

  /** Moves the buses to a moment; the readout is updated with them. */
  const show = useCallback((t: number) => {
    now.current = t;
    const buses = busesAt(loaded?.trails ?? [], t);
    map.current?.getSource<GeoJSONSource>("replay-buses")?.setData(buses);
    setShownTime(t);
    setOnRoad(buses.features.length);
  }, [loaded]);

  useEffect(() => {
    if (loaded) {
      show(now.current);
    }
  }, [loaded, show]);

  // Playback: each frame moves the clock on by the real time passed, times the speed.
  useEffect(() => {
    if (!playing || !loaded) {
      return;
    }
    let frame = 0;
    let last = performance.now();
    const step = (at: number) => {
      const next = now.current + (at - last) * speed;
      last = at;
      if (next >= loaded.to) {
        show(loaded.to);
        setPlaying(false);
        return;
      }
      show(next);
      frame = requestAnimationFrame(step);
    };
    frame = requestAnimationFrame(step);
    return () => cancelAnimationFrame(frame);
  }, [playing, loaded, speed, show]);

  const line = useRef(routeLine({ directionId: null, headsign: "", stops: [] }));
  const allStops = setup?.directions.flatMap((d) => d.stops) ?? [];
  if (setup?.directions[0]) {
    line.current = routeLine(setup.directions[0]);
  }
  useEffect(() => {
    map.current?.getSource<GeoJSONSource>("replay-line")?.setData(line.current);
  });

  const onReady = useCallback((m: MapLibreMap) => {
    map.current = m;
    m.addSource("replay-line", { type: "geojson", data: line.current });
    m.addSource("replay-buses", { type: "geojson", data: busesAt([], 0) });
    m.addLayer({ id: "replay-line", type: "line", source: "replay-line",
      layout: { "line-join": "round", "line-cap": "round" },
      paint: { "line-color": "#14213d", "line-width": 3, "line-opacity": 0.5 } });
    m.addLayer({ id: "replay-buses", type: "circle", source: "replay-buses",
      paint: { "circle-radius": 7, "circle-color": "#e07a1f", "circle-stroke-color": "#ffffff",
        "circle-stroke-width": 2 } });
    show(now.current);
  }, [show]);

  const go = (next: { date?: string; hour?: number }) => {
    const params = new URLSearchParams({ date: next.date ?? date ?? "", hour: String(next.hour ?? hour) });
    router.replace(`${pathname}?${params}`, { scroll: false });
  };

  const routeHref = `/city/${encodeURIComponent(city)}/route/${encodeURIComponent(routeId)}`;
  const buses = loaded?.trails.length ?? 0;
  return (
    <div className="map-page">
      <MapView panel label="Replay map" onReady={onReady} bounds={stopsBounds(allStops) ?? undefined} />
      <aside className="panel">
        <Link href={routeHref} className="back">
          Back to the route
        </Link>
        <h1>Replay{setup ? ` route ${setup.route.name}` : ""}</h1>
        <p className="muted small">
          Where this route&apos;s buses were, as their feed reported them, played back {WINDOW_HOURS} hours at a time.
          A bus that went quiet for more than two minutes is left off until it is heard from again.
        </p>
        {problem && (
          <div className="problem" role="alert">
            <p>{problem}</p>
          </div>
        )}
        {setup && date && (
          <div className="replay-when">
            <label>
              <span>Day</span>
              <input type="date" value={date} max={today(Date.now(), zone)}
                onChange={(e) => isDate(e.target.value) && go({ date: e.target.value })} />
            </label>
            <label>
              <span>From</span>
              <select value={hour} onChange={(e) => go({ hour: Number(e.target.value) })}>
                {HOURS.map((h) => (
                  <option key={h} value={h}>
                    {String(h).padStart(2, "0")}:00
                  </option>
                ))}
              </select>
            </label>
          </div>
        )}
        {loading && <p className="muted">Loading the buses…</p>}
        {loaded && buses === 0 && (
          <p className="muted">No bus on this route was recorded then. Try another day or hour.</p>
        )}
        {loaded && buses > 0 && (
          <div className="player">
            <p className="player-clock" aria-live="off">
              <span className="clock">{clock(shownTime, zone)}</span>
              <span className="muted small">
                {onRoad} of {buses} {buses === 1 ? "bus" : "buses"} on the map · {zone.replace(/_/g, " ")} time
              </span>
            </p>
            <input type="range" className="scrubber" min={loaded.from} max={loaded.to} step={1000}
              value={shownTime} aria-label="Time" aria-valuetext={clock(shownTime, zone)}
              onChange={(e) => show(Number(e.target.value))} />
            <div className="player-controls">
              <button type="button" onClick={() => {
                if (now.current >= loaded.to) {
                  show(loaded.from);
                }
                setPlaying((p) => !p);
              }}>
                {playing ? "Pause" : "Play"}
              </button>
              <label className="weeks">
                <span>Speed</span>
                <select value={speed} onChange={(e) => setSpeed(Number(e.target.value))}>
                  {SPEEDS.map((s) => (
                    <option key={s} value={s}>
                      {s}× (1 minute in {Math.round(60 / s * 10) / 10} s)
                    </option>
                  ))}
                </select>
              </label>
            </div>
            {loaded.truncated && (
              <p className="muted small">
                These hours held more pings than one answer gives, so the replay stops early.
              </p>
            )}
          </div>
        )}
        {setup && <CityCredit publisher={setup.place.publisher} licenceNote={setup.place.licenceNote} />}
      </aside>
    </div>
  );
}
