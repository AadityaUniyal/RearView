"use client";

import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { ApiError, cities as loadCities, reliability, stopRoutes, type City } from "../lib/api";
import { formatWait, hourRange, type Reliability } from "../lib/reliability";
import {
  arrivalQuery, cityClock, clockTime, dayTypeOf, inBatches, parseArrival, waitLines, type Arrival, type DayType,
  type StopRoutes,
} from "../lib/stop";
import SaveStopButton from "./SaveStopButton";

/** How many weeks back the usual wait is taken from. */
const WEEKS = 4;
/** How many routes' figures are asked for at once, so a busy stop does not flood a slow connection. */
const AT_ONCE = 4;

type Figures = { kind: "loading" } | { kind: "failed" } | { kind: "ready"; view: Reliability };

type State =
  | { kind: "loading" }
  | { kind: "failed"; message: string }
  | { kind: "missing"; what: "city" | "stop" }
  | { kind: "ready"; city: City; stop: StopRoutes };

/**
 * One stop: every route that calls there, and how long people usually wait for it when they arrive at a chosen
 * time. The time and day type live in the address, so a link to the page asks the same question; with none
 * there, the page asks about now.
 */
export default function StopView({ city: slug, stopId }: { city: string; stopId: string }) {
  const [state, setState] = useState<State>({ kind: "loading" });
  const [figures, setFigures] = useState<Record<string, Figures>>({});
  const [attempt, setAttempt] = useState(0);
  const router = useRouter();
  const pathname = usePathname();
  const search = useSearchParams();
  // A choice not yet in the address: router.replace lands a moment later, and a second change made before then
  // must build on the first, not on what the address still says. Null inside means "now".
  const [pending, setPending] = useState<{ arrival: Arrival | null } | null>(null);
  useEffect(() => setPending(null), [search]);

  useEffect(() => {
    const abort = new AbortController();
    const signal = abort.signal;
    setState({ kind: "loading" });
    setFigures({});
    Promise.all([loadCities({ signal }), stopRoutes(slug, stopId, { signal })])
      .then(([list, stop]) => {
        const city = list.find((c) => c.slug === slug);
        if (!city) {
          setState({ kind: "missing", what: "city" });
          return;
        }
        setState({ kind: "ready", city, stop });
        setFigures(Object.fromEntries(stop.routes.map((r) => [r.id, { kind: "loading" } as Figures])));
        void inBatches(stop.routes, AT_ONCE, async (route) => {
          let next: Figures;
          try {
            next = { kind: "ready", view: await reliability(slug, route.id, stopId, WEEKS, { signal }) };
          } catch {
            next = { kind: "failed" };
          }
          if (!signal.aborted) {
            setFigures((all) => ({ ...all, [route.id]: next }));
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
  const choose = useCallback((next: Arrival | null) => {
    setPending({ arrival: next });
    router.replace(next ? `${pathname}?${arrivalQuery(next)}` : pathname, { scroll: false });
  }, [router, pathname]);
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
  const asked = pending ? pending.arrival : parseArrival(search.get("at"), search.get("day"));
  const now = cityClock(Date.now(), city.timezone);
  const arrival: Arrival = asked ?? { hour: now.hour, minute: now.minute, dayType: dayTypeOf(now.weekday) };
  const setTime = (value: string) => {
    const picked = parseArrival(value, arrival.dayType);
    if (picked) {
      choose(picked);
    }
  };
  const setDay = (dayType: DayType) => choose({ ...arrival, dayType });

  return (
    <article className="doc" aria-live="polite">
      <Link href={cityHref} className="back">
        {city.name}
      </Link>
      <h1>{stop.stop.name}</h1>
      <SaveStopButton stop={{ city: slug, stopId: stop.stop.id, name: stop.stop.name }} />
      <form className="arrival" onSubmit={(e) => e.preventDefault()}>
        <label>
          <span>If I arrive at</span>
          <input type="time" step={300} value={clockTime(arrival)} onChange={(e) => setTime(e.target.value)} />
        </label>
        <div className="toggle" role="group" aria-label="Which days">
          {(["weekday", "weekend"] as const).map((d) => (
            <button key={d} type="button" aria-pressed={arrival.dayType === d} onClick={() => setDay(d)}>
              {d === "weekday" ? "Weekday" : "Weekend"}
            </button>
          ))}
        </div>
        {asked && (
          <button type="button" className="link-button" onClick={() => choose(null)}>
            Now
          </button>
        )}
      </form>
      <p className="lead">
        How long people usually waited here between {hourRange(arrival.hour)} on a {arrival.dayType}, from up to
        {" "}{WEEKS} weeks of records. These are past waits, not live arrivals.
      </p>
      <ul className="choices stop-routes">
        {stop.routes.map((route) => {
          const entry = figures[route.id] ?? { kind: "loading" };
          const href = `${cityHref}/route/${encodeURIComponent(route.id)}?stop=${encodeURIComponent(stop.stop.id)}`;
          const rows: { key: string; heading: string; wait: string }[] = entry.kind === "ready"
            ? (() => {
              const lines = waitLines(route, entry.view, arrival.hour, arrival.dayType);
              return (lines.length > 0 ? lines : [{ directionId: null, headsign: "", wait: null }]).map((l) => ({
                key: String(l.directionId), heading: l.headsign,
                wait: l.wait ? `usually ${formatWait(l.wait.seconds)}` : "not measured yet" }));
            })()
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
        Times are {city.timezone.replace(/_/g, " ")} time. Choose a route to see every hour of the week.
      </p>
    </article>
  );
}
