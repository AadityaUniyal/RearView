"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { stopWaits, type City } from "../lib/api";
import { loadStops, type SavedStop } from "../lib/myStops";
import { formatWait } from "../lib/reliability";
import { cityClock, dayTypeOf, soonest, type Soonest } from "../lib/stop";
import { fetchedLabel, recallFigures, rememberFigure, type Figure } from "../lib/stopFigures";

/** How many weeks back the usual wait is taken from, as on the stop page. */
const WEEKS = 4;

type Wait =
  | { kind: "loading" }
  | { kind: "failed" }
  | { kind: "ready"; soonest: Soonest | null }
  /** The last figure kept in this browser, shown when a fresh one cannot be had. */
  | { kind: "kept"; figure: Figure };

const keyOf = (s: SavedStop) => `${s.city}\u0000${s.stopId}`;

/**
 * The stops saved in this browser, each with its shortest usual wait now on its city's clocks: one small request
 * per stop. Each answer is kept, so with no signal, or no list of cities, the last one is shown with the time it
 * was fetched. Nothing is shown until something is saved.
 *
 * `cities` is null when the list of cities could not be loaded, which is what no signal looks like here.
 */
export default function MyStops({ cities }: { cities: City[] | null }) {
  const [saved, setSaved] = useState<SavedStop[]>([]);
  const [waits, setWaits] = useState<Record<string, Wait>>({});

  useEffect(() => {
    try {
      setSaved(loadStops(window.localStorage));
    } catch {
      setSaved([]);
    }
  }, []);

  useEffect(() => {
    const abort = new AbortController();
    const store = window.localStorage;
    const kept = (() => {
      try {
        return recallFigures(store);
      } catch {
        return {};
      }
    })();
    const fallback = (key: string): Wait => (kept[key] ? { kind: "kept", figure: kept[key] } : { kind: "failed" });
    const keys = saved.map(keyOf);
    const zones = new Map((cities ?? []).map((c) => [c.slug, c.timezone]));
    for (const stop of saved) {
      const key = keyOf(stop);
      if (cities === null) {
        setWaits((all) => ({ ...all, [key]: fallback(key) }));
        continue;
      }
      const zone = zones.get(stop.city);
      if (!zone) {
        continue;
      }
      const now = cityClock(Date.now(), zone);
      const day = dayTypeOf(now.weekday);
      setWaits((all) => ({ ...all, [key]: { kind: "loading" } }));
      stopWaits(stop.city, stop.stopId, now.hour, day, WEEKS, { signal: abort.signal })
        .then((answer) => {
          const best = soonest(answer);
          try {
            rememberFigure(store, key, { soonest: best, hour: now.hour, day, fetchedAt: Date.now() }, keys);
          } catch {
            // A browser without storage still shows the fresh figure.
          }
          setWaits((all) => ({ ...all, [key]: { kind: "ready", soonest: best } }));
        })
        .catch(() => {
          if (!abort.signal.aborted) {
            setWaits((all) => ({ ...all, [key]: fallback(key) }));
          }
        });
    }
    return () => abort.abort();
  }, [saved, cities]);

  if (saved.length === 0) {
    return null;
  }
  const names = new Map((cities ?? []).map((c) => [c.slug, c.name]));
  const manyCities = new Set(saved.map((s) => s.city)).size > 1;
  return (
    <section className="my-stops" aria-labelledby="my-stops">
      <h2 id="my-stops">My stops</h2>
      <p className="muted small">
        {cities === null
          ? "No connection: the last figures fetched in this browser, from past records."
          : "The shortest usual wait at this hour, from past records. Saved in this browser only."}
      </p>
      <ul className="choices">
        {saved.map((stop) => {
          const cityName = names.get(stop.city);
          const wait = waits[keyOf(stop)];
          let detail: string;
          if (cities !== null && !cityName) {
            detail = "city no longer served";
          } else if (!wait || wait.kind === "loading") {
            detail = "loading…";
          } else if (wait.kind === "failed") {
            detail = "could not be loaded";
          } else if (wait.kind === "kept") {
            const { figure } = wait;
            const what = figure.soonest === null
              ? "not measured"
              : `${formatWait(figure.soonest.averageWaitSeconds)} for ${figure.soonest.routeName}`;
            const hour = `${String(figure.hour).padStart(2, "0")}:00`;
            detail = `${what} at ${hour} on a ${figure.day}, as of ${fetchedLabel(figure.fetchedAt, Date.now())}`;
          } else if (wait.soonest === null) {
            detail = "not measured at this hour";
          } else {
            detail = `${formatWait(wait.soonest.averageWaitSeconds)} for ${wait.soonest.routeName}`;
          }
          return (
            <li key={keyOf(stop)}>
              <Link href={`/city/${encodeURIComponent(stop.city)}/stop/${encodeURIComponent(stop.stopId)}`}>
                <span>
                  <span className="choice-name">{stop.name}</span>
                  {manyCities && cityName && <span className="choice-detail"> {cityName}</span>}
                </span>
                <span className="choice-detail">{detail}</span>
              </Link>
            </li>
          );
        })}
      </ul>
    </section>
  );
}
