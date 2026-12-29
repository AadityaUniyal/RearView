"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { ApiError, segment } from "../lib/api";
import { feeds as loadFeeds, signedOut, type FeedView, type Session } from "../lib/admin";
import StatePill from "./StatePill";

type Props = { session: Session; ended: () => void };

/** Every feed with what it is doing now, asked for again every 15 seconds while the page is in view. */
export default function FeedList({ session, ended }: Props) {
  const [list, setList] = useState<FeedView[] | null>(null);
  const [problem, setProblem] = useState<string | null>(null);

  const load = useCallback((signal?: AbortSignal) => {
    loadFeeds(session.token, { signal })
      .then((answer) => {
        setList(answer);
        setProblem(null);
      })
      .catch((e: unknown) => {
        if (signal?.aborted) {
          return;
        }
        if (signedOut(e)) {
          ended();
        } else {
          setProblem(e instanceof ApiError ? e.message : "the feeds could not be loaded");
        }
      });
  }, [session.token, ended]);

  useEffect(() => {
    const abort = new AbortController();
    const ask = () => {
      if (document.visibilityState === "visible") {
        load(abort.signal);
      }
    };
    ask();
    const timer = setInterval(ask, 15_000);
    document.addEventListener("visibilitychange", ask);
    return () => {
      clearInterval(timer);
      document.removeEventListener("visibilitychange", ask);
      abort.abort();
    };
  }, [load]);

  return (
    <>
      <div className="title-row">
        <h1>Feeds</h1>
        <Link href="/admin/feeds/new" className="button primary">
          Add a feed
        </Link>
      </div>
      <p className="lead">
        Each feed is one publisher&apos;s live bus positions and timetable, and serves one city. A feed&apos;s key is
        stored encrypted and never shown again.
      </p>
      {problem && (
        <p className="form-problem" role="alert">
          {problem}
        </p>
      )}
      {list === null && !problem && <p className="muted">Loading feeds…</p>}
      {list !== null && list.length === 0 && (
        <p className="notice">No feed yet. Add the first to start serving a city.</p>
      )}
      {list !== null && list.length > 0 && (
        <table className="feeds">
          <thead>
            <tr>
              <th scope="col">City</th>
              <th scope="col">State</th>
              <th scope="col">Every</th>
              <th scope="col">Key</th>
            </tr>
          </thead>
          <tbody>
            {list.map((f) => (
              <tr key={f.id}>
                <th scope="row">
                  <Link href={`/admin/feeds/${segment(f.id)}`}>{f.city}</Link>
                  <span className="muted small feed-ids">
                    {f.agency} · {f.id} · /city/{f.slug}
                  </span>
                </th>
                <td>
                  <StatePill state={f.state} />
                  {f.stateDetail && <span className="muted small state-detail">{f.stateDetail}</span>}
                </td>
                <td className="num">{f.pollIntervalSeconds} s</td>
                <td>{f.keyPlacement === "NONE" ? "none needed" : f.hasKey ? "stored" : "missing"}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </>
  );
}
