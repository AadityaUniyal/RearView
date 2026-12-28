"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { ApiError, routes as loadRoutes, type Route } from "../lib/api";
import { LIST_LIMIT, matchingRoutes, routeDetail } from "../lib/routes";

type State = { kind: "loading" } | { kind: "failed"; message: string } | { kind: "ready"; routes: Route[] };

/** A city's routes, narrowed by number or name as it is typed. */
export default function RoutePicker({ city }: { city: string }) {
  const [state, setState] = useState<State>({ kind: "loading" });
  const [query, setQuery] = useState("");
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const abort = new AbortController();
    setState({ kind: "loading" });
    loadRoutes(city, { signal: abort.signal })
      .then((list) => setState({ kind: "ready", routes: list }))
      .catch((e: unknown) => {
        if (!abort.signal.aborted) {
          setState({ kind: "failed", message: e instanceof ApiError ? e.message : "the routes could not be loaded" });
        }
      });
    return () => abort.abort();
  }, [city, attempt]);

  if (state.kind === "loading") {
    return <p className="muted">Loading routes…</p>;
  }
  if (state.kind === "failed") {
    return (
      <div className="problem" role="alert">
        <p>Routes could not be loaded: {state.message}.</p>
        <button type="button" onClick={() => setAttempt((n) => n + 1)}>
          Try again
        </button>
      </div>
    );
  }
  if (state.routes.length === 0) {
    return <p className="muted">This city&apos;s timetable has no routes yet.</p>;
  }
  const found = matchingRoutes(state.routes, query);
  const listed = found.slice(0, LIST_LIMIT);
  return (
    <section aria-labelledby="routes-heading">
      <h2 id="routes-heading">Routes</h2>
      <label className="search">
        <span>Find a route by number or place</span>
        <input type="search" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="534, Mehrauli, …"
          autoComplete="off" inputMode="search" />
      </label>
      {found.length === 0 && <p className="muted">No route matches “{query.trim()}”.</p>}
      <ul className="choices">
        {listed.map((route) => (
          <li key={route.id}>
            <Link href={`/city/${encodeURIComponent(city)}/route/${encodeURIComponent(route.id)}`}>
              <span className="choice-name">{route.name}</span>
              <span className="choice-detail">{routeDetail(route)}</span>
            </Link>
          </li>
        ))}
      </ul>
      {found.length > listed.length && (
        <p className="muted small">
          Showing {listed.length} of {found.length.toLocaleString("en-IN")}. Type a number or a place to narrow them.
        </p>
      )}
    </section>
  );
}
