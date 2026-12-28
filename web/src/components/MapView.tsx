"use client";

import "maplibre-gl/dist/maplibre-gl.css";
import type { Map as MapLibreMap } from "maplibre-gl";
import { useEffect, useRef } from "react";
import { INDIA_BOUNDS, paddingBeside, styleUrl, WORKER_URL } from "../lib/map";

type Bounds = [number, number, number, number];

type Props = {
  /** Where to look, as [west, south, east, north]. All of India when left out. */
  bounds?: Bounds;
  /** Called once the map and its style have loaded, to add layers. */
  onReady?: (map: MapLibreMap) => void;
  label?: string;
  /** Whether a panel covers part of the map, so places are fitted beside it. */
  panel?: boolean;
};

/**
 * A full-size MapLibre map. MapLibre needs a browser, so it is loaded only once the page is in one: it never runs
 * on the server and stays out of the first download.
 */
export default function MapView({ bounds, onReady, label = "Map", panel = false }: Props) {
  const container = useRef<HTMLDivElement>(null);
  const map = useRef<MapLibreMap | null>(null);
  const ready = useRef(onReady);
  ready.current = onReady;

  // Compared by value, so a caller passing a fresh array with the same corners does not move the map.
  const corners = (bounds ?? INDIA_BOUNDS).join(",");
  const shown = useRef(corners);

  useEffect(() => {
    let gone = false;
    let created: MapLibreMap | null = null;
    import("maplibre-gl").then(({ Map, NavigationControl, setWorkerUrl }) => {
      if (gone || !container.current) {
        return;
      }
      setWorkerUrl(WORKER_URL);
      created = new Map({
        container: container.current,
        style: styleUrl(process.env.NEXT_PUBLIC_MAP_STYLE_URL),
        bounds: parse(shown.current),
        fitBoundsOptions: { padding: paddingBeside(container.current.clientWidth, container.current.clientHeight, panel) },
        attributionControl: { compact: true },
      });
      created.addControl(new NavigationControl({ showCompass: false }), "top-right");
      const made = created;
      made.on("load", () => ready.current?.(made));
      map.current = made;
    });
    return () => {
      gone = true;
      created?.remove();
      map.current = null;
    };
  }, []);

  useEffect(() => {
    if (corners === shown.current) {
      return;
    }
    shown.current = corners;
    const m = map.current;
    if (m) {
      const box = m.getContainer();
      m.fitBounds(parse(corners), { padding: paddingBeside(box.clientWidth, box.clientHeight, panel), duration: 600 });
    }
  }, [corners, panel]);

  return <div ref={container} className="map" role="region" aria-label={label} />;
}

function parse(corners: string): Bounds {
  return corners.split(",").map(Number) as Bounds;
}
