import { version as maplibreVersion } from "maplibre-gl/package.json";

/**
 * The base map. OpenFreeMap's public instance needs no account or key and states no request limits; MapLibre
 * shows the attribution it asks for (OpenFreeMap, OpenMapTiles, OpenStreetMap) from the style itself. It comes
 * with no uptime promise, so the style can be swapped with NEXT_PUBLIC_MAP_STYLE_URL.
 */
export const DEFAULT_STYLE_URL = "https://tiles.openfreemap.org/styles/liberty";

/**
 * MapLibre's worker, copied into public/ by scripts/copy-map-worker.mjs. The version keeps a browser from pairing
 * a cached worker with a newer MapLibre.
 */
export const WORKER_URL = `/maplibre/maplibre-gl-worker.mjs?v=${maplibreVersion}`;

/** All of India, as [west, south, east, north], for when no city is chosen. */
export const INDIA_BOUNDS: [number, number, number, number] = [68.1, 6.5, 97.4, 35.7];

export function styleUrl(configured: string | undefined): string {
  const raw = configured?.trim();
  if (!raw) {
    return DEFAULT_STYLE_URL;
  }
  try {
    const url = new URL(raw);
    if (url.protocol === "https:" || (url.protocol === "http:" && isLocal(url.hostname))) {
      return url.href;
    }
  } catch {
    // fall through to the default
  }
  return DEFAULT_STYLE_URL;
}

function isLocal(hostname: string): boolean {
  return hostname === "localhost" || hostname === "127.0.0.1" || hostname === "[::1]";
}

export type Padding = { top: number; right: number; bottom: number; left: number };

/** Narrower than this, the panel sits along the bottom of the map instead of down its left side. */
export const NARROW = 560;
const PANEL_WIDTH = 360;
const GAP = 16;
const EDGE = 24;

/**
 * Room to leave when fitting a place on a map that has a panel over it, so the place shows beside the panel, or
 * above it on a phone, and not underneath. The panel's size here matches globals.css.
 */
export function paddingBeside(width: number, height: number, panel: boolean): Padding {
  if (!panel) {
    return { top: EDGE, right: EDGE, bottom: EDGE, left: EDGE };
  }
  if (width <= NARROW) {
    return { top: EDGE, right: EDGE, bottom: Math.round(height * 0.55) + GAP + EDGE, left: EDGE };
  }
  return { top: EDGE, right: EDGE + 32, bottom: EDGE, left: Math.min(PANEL_WIDTH, width - 2 * GAP) + 2 * GAP };
}
