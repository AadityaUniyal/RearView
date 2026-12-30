"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { ApiError, cities as loadCities, reliability, stopRoutes, type City } from "../lib/api";
import { formatWait, hourRange } from "../lib/reliability";
import { cityClock, dayTypeOf, inBatches, waitLines, type StopRoutes, type WaitLine } from "../lib/stop";

/** How many weeks back the usual wait is taken from. */
const WEEKS = 4;
/** How many routes' figures are asked for at once, so a busy stop does not flood a slow connection. */
const AT_ONCE = 4;

type Lines = { kind: "loading" } | { kind: "failed" } | { kind: "ready"; lines: WaitLine[] };

type State =
  | { kind: "loading" }
  | { kind: "failed"; message: string }
  | { kind: "missing"; what: "city" | "stop" }
  | { kind: "ready"; city: City; stop: StopRoutes };

/** One stop: every route that calls there, and how long people usually wait for it at this time of day. */
export default function StopView({ city: slug, stopId }: { city: string; stopId: string }) {
  const [state, setState] = useState<State>({ kind: "loading" });
  const [lines, setLines] = useState<Record<string, Lines>>({});
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const abort = new AbortController();
    const signal = abort.signal;
    setState({ kind: "loading" });
    setLines({});
    Promise.all([loadCities({ signal }), stopRoutes(slug, stopId, { signal })])
      .then(([list, stop]) => {
        const city = list.find((c) => c.slug === slug);
        if (!city) {
          setState({ kind: "missing", what: "city" });
          return;
        }
        setState({ kind: "ready", city, stop });
        const now = cityClock(Date.now(), city.timezone);
        setLines(Object.fromEntries(stop.routes.map((r) => [r.id, { kind: "loading" } as Lines])));
        void inBatches(stop.routes, AT_ONCE, async (route) => {
          let next: Lines;
          try {
            const view = await reliability(slug, route.id, stopId, WEEKS, { signal });
            next = { kind: "ready", lines: waitLines(route, view, now.hour, dayTypeOf(now.weekday)) };
          } catch {
            next = { kind: "failed" };
          }
          if (!signal.aborted) {
            setLines((all) => ({ ...all, [route.id]: next }));
          }
        });
      })
      .catch((e: unknown) => {
        if (signal.aborted) {
          return;
        }
        if (e instanceof ApiError && e.status === 404) {
          setState({ kind: "missing", what: e.message === "no such city" ? "city" : "stop" });
        } else {
          setState({ kind: "failed", message: e instanceof ApiError ? e.message : "the stop could not be loaded" });
        }
      });
    return () => abort.abort();
  }, [slug, stopId, attempt]);

  const retry = useCallback(() => setAttempt((n) => n + 1), []);
  const cityHref = `/city/${encodeURIComponent(slug)}`;

  if (state.kind !== "ready") {
    return (
      <article className="doc" aria-live="polite">
        <Link href={state.kind === "missing" && state.what === "city" ? "/" : cityHref} className="back">
          {state.kind === "missing" && state.what === "city" ? "All cities" : "Back to the city"}
        </Link>
        {state.kind === "loading" && <p className="muted">Loading…</p>}
        {state.kind === "failed" && (
          <div className="problem" role="alert">
            <p>This stop could not be loaded: {state.message}.</p>
            <button type="button" onClick={retry}>
              Try again
            </button>
          </div>
        )}
        {state.kind === "missing" && (
          <>
            <h1>No such {state.what}</h1>
            <p className="muted">
              {state.what === "city"
                ? `RearView does not serve a city called “${slug}”.`
                : "No bus in this city's timetable calls at this stop. It may have been renamed or removed."}
            </p>
          </>
        )}
      </article>
    );
  }

  const { city, stop } = state;
  const now = cityClock(Date.now(), city.timezone);
  const dayType = dayTypeOf(now.weekday);
  return (
    <article className="doc" aria-live="polite">
      <Link href={cityHref} className="back">
        {city.name}
      </Link>
      <h1>{stop.stop.name}</h1>
      <p className="lead">
        How long people usually wait here between {hourRange(now.hour)} on a {dayType}, from up to {WEEKS} weeks of records.
        These are past waits, not live arrivals.
      </p>
      <ul className="choices stop-routes">
        {stop.routes.map((route) => {
          const entry = lines[route.id] ?? { kind: "loading" };
          const href = `${cityHref}/route/${encodeURIComponent(route.id)}?stop=${encodeURIComponent(stop.stop.id)}`;
          const rows: { key: string; heading: string; wait: string }[] = entry.kind === "ready"
            ? (entry.lines.length > 0 ? entry.lines : [{ directionId: null, headsign: "", wait: null }]).map((l) => ({
              key: String(l.directionId), heading: l.headsign, wait: l.wait ? `usually ${formatWait(l.wait.seconds)}`
                : "not measured yet" }))
            : [{ key: "x", heading: "", wait: entry.kind === "loading" ? "loading…" : "could not be loaded" }];
          return rows.map((row) => (
            <li key={`${route.id}-${row.key}`}>
              <Link href={href}>
                <span>
                  <span className="choice-name">{route.name}</span>
                  {row.heading && (
                    <span className="choice-detail">
                      {" "}
                      <span aria-hidden="true">→</span>
                      <span className="visually-hidden">towards</span> {row.heading}
                    </span>
                  )}
                </span>
                <span className="choice-detail">{row.wait}</span>
              </Link>
            </li>
          ));
        })}
      </ul>
      <p className="muted small">
        Hours are {city.timezone.replace(/_/g, " ")} time. Choose a route to see every hour of the week.
      </p>
    </article>
  );
}
