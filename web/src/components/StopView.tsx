"use client";

import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { ApiError, cities as loadCities, stopRoutes, stopWaits, type City } from "../lib/api";
import { formatWait, hourRange } from "../lib/reliability";
import {
  arrivalQuery, cityClock, clockTime, dayTypeOf, parseArrival, type Arrival, type DayType, type StopRoutes,
  type StopWaits,
} from "../lib/stop";
import SaveStopButton from "./SaveStopButton";

/** How many weeks back the usual wait is taken from. */
const WEEKS = 4;
/** The server's waits for one hour and day type; a new hour or day type asks again, a new minute does not. */
type Waits = { kind: "loading" } | { kind: "failed" } | { kind: "ready"; waits: StopWaits };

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
  const [waits, setWaits] = useState<Waits>({ kind: "loading" });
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
    Promise.all([loadCities({ signal }), stopRoutes(slug, stopId, { signal })])
      .then(([list, stop]) => {
        const city = list.find((c) => c.slug === slug);
        if (!city) {
          setState({ kind: "missing", what: "city" });
          return;
        }
        setState({ kind: "ready", city, stop });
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

  const zone = state.kind === "ready" ? state.city.timezone : null;
  const asked = pending ? pending.arrival : parseArrival(search.get("at"), search.get("day"));
  const now = zone ? cityClock(Date.now(), zone) : null;
  const arrival: Arrival | null = asked
    ?? (now ? { hour: now.hour, minute: now.minute, dayType: dayTypeOf(now.weekday) } : null);
  const hour = arrival?.hour ?? null;
  const dayType = arrival?.dayType ?? null;

  useEffect(() => {
    if (hour === null || dayType === null) {
      return;
    }
    const abort = new AbortController();
    setWaits({ kind: "loading" });
    stopWaits(slug, stopId, hour, dayType, WEEKS, { signal: abort.signal })
      .then((answer) => setWaits({ kind: "ready", waits: answer }))
      .catch(() => {
        if (!abort.signal.aborted) {
          setWaits({ kind: "failed" });
        }
      });
    return () => abort.abort();
  }, [slug, stopId, hour, dayType, attempt]);

  if (state.kind !== "ready" || arrival === null) {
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
          const href = `${cityHref}/route/${encodeURIComponent(route.id)}?stop=${encodeURIComponent(stop.stop.id)}`;
          const lines = waits.kind === "ready" ? waits.waits.routes.find((r) => r.id === route.id)?.lines ?? [] : [];
          const rows: { key: string; heading: string; wait: string }[] = waits.kind === "ready"
            ? (lines.length > 0 ? lines : [null]).map((l) => ({ key: String(l?.directionId), heading: l?.headsign ?? "",
              wait: l && l.averageWaitSeconds !== null ? `usually ${formatWait(l.averageWaitSeconds)}`
                : "not measured yet" }))
            : [{ key: "x", heading: "", wait: waits.kind === "loading" ? "loading…" : "could not be loaded" }];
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
