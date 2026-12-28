"use client";

import type { GeoJSONSource, Map as MapLibreMap } from "maplibre-gl";
import { useEffect, useState } from "react";
import { ApiError, live as loadLive } from "../lib/api";
import { liveBuses, liveSummary, noBuses, REFRESH_MS } from "../lib/live";

type Props = { map: MapLibreMap | null; city: string; routeId: string | null; zone: string };

const SOURCE = "live-buses";

/**
 * Buses seen in the last few minutes, drawn on the map as context and asked for again every 15 seconds while the
 * page is in view. A switch hides them; the reliability figures never depend on them.
 */
export default function LiveLayer({ map, city, routeId, zone }: Props) {
  const [on, setOn] = useState(true);
  const [summary, setSummary] = useState<string | null>(null);
  const [at, setAt] = useState<string | null>(null);
  const [problem, setProblem] = useState<string | null>(null);

  // The layer, once the map is there; drawn under nothing else the page adds later.
  useEffect(() => {
    if (!map || map.getSource(SOURCE)) {
      return;
    }
    map.addSource(SOURCE, { type: "geojson", data: noBuses() });
    map.addLayer({
      id: SOURCE,
      type: "circle",
      source: SOURCE,
      paint: {
        "circle-radius": 5,
        "circle-color": "#3d4a66",
        "circle-opacity": ["case", ["get", "fresh"], 0.9, 0.35],
        "circle-stroke-color": "#ffffff",
        "circle-stroke-width": 1.5,
        "circle-stroke-opacity": ["case", ["get", "fresh"], 1, 0.4],
      },
    });
  }, [map]);

  useEffect(() => {
    if (!map) {
      return;
    }
    if (map.getLayer(SOURCE)) {
      map.setLayoutProperty(SOURCE, "visibility", on ? "visible" : "none");
    }
    if (!on) {
      return;
    }
    let abort = new AbortController();
    const ask = () => {
      if (document.visibilityState !== "visible") {
        return;
      }
      abort.abort();
      abort = new AbortController();
      loadLive(city, routeId, { signal: abort.signal })
        .then((view) => {
          map.getSource<GeoJSONSource>(SOURCE)?.setData(liveBuses(view));
          setSummary(liveSummary(view));
          setAt(new Intl.DateTimeFormat("en-GB", { timeZone: zone, hour: "2-digit", minute: "2-digit",
            second: "2-digit", hourCycle: "h23" }).format(Date.parse(view.at)));
          setProblem(null);
        })
        .catch((e: unknown) => {
          if (!abort.signal.aborted) {
            setProblem(e instanceof ApiError ? e.message : "live positions could not be loaded");
          }
        });
    };
    ask();
    const timer = setInterval(ask, REFRESH_MS);
    document.addEventListener("visibilitychange", ask);
    return () => {
      clearInterval(timer);
      document.removeEventListener("visibilitychange", ask);
      abort.abort();
    };
  }, [map, city, routeId, zone, on]);

  return (
    <div className="live">
      <label className="live-switch">
        <input type="checkbox" checked={on} onChange={(e) => setOn(e.target.checked)} />
        <span>Show buses now</span>
      </label>
      {on && (
        <p className="muted small" aria-live="polite">
          {problem
            ? `Live positions are unavailable: ${problem}.`
            : summary
              ? `${summary}${at ? `, as of ${at}` : ""}. Shown for context only; the waits come from finished hours.`
              : "Loading live positions…"}
        </p>
      )}
    </div>
  );
}
