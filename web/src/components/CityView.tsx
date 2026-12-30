"use client";

import type { Map as MapLibreMap } from "maplibre-gl";
import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { ApiError, cities as loadCities, type City } from "../lib/api";
import { boundsOf, routeCount } from "../lib/cities";
import LiveLayer from "./LiveLayer";
import CityCredit from "./CityCredit";
import MapView from "./MapView";
import RoutePicker from "./RoutePicker";
import StopSearchBox from "./StopSearchBox";

type State =
  | { kind: "loading" }
  | { kind: "failed"; message: string }
  | { kind: "missing" }
  | { kind: "ready"; city: City };

/** One city: its map, and from there its routes. */
export default function CityView({ slug }: { slug: string }) {
  const [state, setState] = useState<State>({ kind: "loading" });
  const [map, setMap] = useState<MapLibreMap | null>(null);

  const load = useCallback((signal?: AbortSignal) => {
    setState({ kind: "loading" });
    loadCities({ signal })
      .then((list) => {
        const city = list.find((c) => c.slug === slug);
        setState(city ? { kind: "ready", city } : { kind: "missing" });
      })
      .catch((e: unknown) => {
        if (!signal?.aborted) {
          setState({ kind: "failed", message: e instanceof ApiError ? e.message : "the city could not be loaded" });
        }
      });
  }, [slug]);

  useEffect(() => {
    const abort = new AbortController();
    load(abort.signal);
    return () => abort.abort();
  }, [load]);

  const city = state.kind === "ready" ? state.city : null;
  return (
    <div className="map-page">
      <MapView panel label={city ? `Map of ${city.name}` : "Map"} bounds={(city && boundsOf(city)) ?? undefined}
        onReady={setMap} />
      <aside className="panel" aria-live="polite">
        <Link href="/" className="back">
          All cities
        </Link>
        {state.kind === "loading" && <p className="muted">Loading…</p>}
        {state.kind === "failed" && (
          <div className="problem" role="alert">
            <p>This city could not be loaded: {state.message}.</p>
            <button type="button" onClick={() => load()}>
              Try again
            </button>
          </div>
        )}
        {state.kind === "missing" && (
          <>
            <h1>No such city</h1>
            <p className="muted">RearView does not serve a city called “{slug}”. It may have been removed.</p>
          </>
        )}
        {city && (
          <>
            <h1>{city.name}</h1>
            <p className="muted">
              {routeCount(city.routes)} · hours in {city.timezone.replace(/_/g, " ")} time
            </p>
            <LiveLayer map={map} city={city.slug} routeId={null} zone={city.timezone} />
            <StopSearchBox city={city.slug} />
            <RoutePicker city={city.slug} />
            <CityCredit publisher={city.publisher} licenceNote={city.licenceNote} />
          </>
        )}
      </aside>
    </div>
  );
}
