"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { ApiError, searchStops, type StopMatches } from "../lib/api";

/** How many stops a search shows; enough to pick from on a phone without scrolling far. */
const SHOWN = 8;
/** How long typing must pause before the server is asked, so each key does not send a request. */
const PAUSE_MS = 250;

type State =
  | { kind: "idle" }
  | { kind: "searching" }
  | { kind: "failed"; message: string }
  | { kind: "ready"; query: string; matches: StopMatches };

/** A city's stops, found by name as it is typed; each leads to the stop's page. */
export default function StopSearchBox({ city }: { city: string }) {
  const [query, setQuery] = useState("");
  const [state, setState] = useState<State>({ kind: "idle" });

  useEffect(() => {
    const typed = query.trim();
    if (typed === "") {
      setState({ kind: "idle" });
      return;
    }
    const abort = new AbortController();
    const timer = setTimeout(() => {
      setState({ kind: "searching" });
      searchStops(city, typed, SHOWN, { signal: abort.signal })
        .then((matches) => setState({ kind: "ready", query: typed, matches }))
        .catch((e: unknown) => {
          if (!abort.signal.aborted) {
            setState({ kind: "failed", message: e instanceof ApiError ? e.message : "the search failed" });
          }
        });
    }, PAUSE_MS);
    return () => {
      clearTimeout(timer);
      abort.abort();
    };
  }, [city, query]);

  return (
    <section aria-labelledby="stops-heading">
      <h2 id="stops-heading">Your stop</h2>
      <label className="search">
        <span>Find a stop by name</span>
        <input type="search" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="The name on the stop"
          autoComplete="off" inputMode="search" maxLength={100} />
      </label>
      <div aria-live="polite">
        {state.kind === "searching" && <p className="muted small">Searching…</p>}
        {state.kind === "failed" && <p className="problem small" role="alert">Stops could not be searched: {state.message}.</p>}
        {state.kind === "ready" && state.matches.total === 0 && (
          <p className="muted">No stop matches “{state.query}”.</p>
        )}
        {state.kind === "ready" && state.matches.total > 0 && (
          <>
            <ul className="choices">
              {state.matches.stops.map((stop) => (
                <li key={stop.id}>
                  <Link href={`/city/${encodeURIComponent(city)}/stop/${encodeURIComponent(stop.id)}`}>
                    <span className="choice-name">{stop.name}</span>
                  </Link>
                </li>
              ))}
            </ul>
            {state.matches.total > state.matches.stops.length && (
              <p className="muted small">
                Showing {state.matches.stops.length} of {state.matches.total.toLocaleString("en-IN")}. Type more of
                the name to narrow them.
              </p>
            )}
          </>
        )}
      </div>
    </section>
  );
}
