"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { stopWaits, type City } from "../lib/api";
import { loadStops, type SavedStop } from "../lib/myStops";
import { formatWait } from "../lib/reliability";
import { cityClock, dayTypeOf, soonest, type Soonest } from "../lib/stop";

/** How many weeks back the usual wait is taken from, as on the stop page. */
const WEEKS = 4;

type Wait = { kind: "loading" } | { kind: "failed" } | { kind: "ready"; soonest: Soonest | null };

const keyOf = (s: SavedStop) => `${s.city}\u0000${s.stopId}`;

/**
 * The stops saved in this browser, each with its shortest usual wait now on its city's clocks: one small request
 * per stop. Nothing is shown until something is saved.
 */
export default function MyStops({ cities }: { cities: City[] }) {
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
    const zones = new Map(cities.map((c) => [c.slug, c.timezone]));
    for (const stop of saved) {
      const zone = zones.get(stop.city);
      if (!zone) {
        continue;
      }
      const now = cityClock(Date.now(), zone);
      setWaits((all) => ({ ...all, [keyOf(stop)]: { kind: "loading" } }));
      stopWaits(stop.city, stop.stopId, now.hour, dayTypeOf(now.weekday), WEEKS, { signal: abort.signal })
        .then((answer) => setWaits((all) => ({ ...all, [keyOf(stop)]: { kind: "ready", soonest: soonest(answer) } })))
        .catch(() => {
          if (!abort.signal.aborted) {
            setWaits((all) => ({ ...all, [keyOf(stop)]: { kind: "failed" } }));
          }
        });
    }
    return () => abort.abort();
  }, [saved, cities]);

  if (saved.length === 0) {
    return null;
  }
  const names = new Map(cities.map((c) => [c.slug, c.name]));
  const manyCities = new Set(saved.map((s) => s.city)).size > 1;
  return (
    <section className="my-stops" aria-labelledby="my-stops">
      <h2 id="my-stops">My stops</h2>
      <p className="muted small">The shortest usual wait at this hour, from past records. Saved in this browser only.</p>
      <ul className="choices">
        {saved.map((stop) => {
          const cityName = names.get(stop.city);
          const wait = waits[keyOf(stop)];
          let detail: string;
          if (!cityName) {
            detail = "city no longer served";
          } else if (!wait || wait.kind === "loading") {
            detail = "loading…";
          } else if (wait.kind === "failed") {
            detail = "could not be loaded";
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
