"use client";

import { useEffect, useState } from "react";
import { ApiError } from "../lib/api";
import { health as loadHealth, healthRows, signedOut, type HealthView, type Session } from "../lib/admin";

type Props = { session: Session; ended: () => void; id: string };

const when = new Intl.DateTimeFormat("en-IN", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit",
  hourCycle: "h23" });

/** How usable a feed's snapshots have been today and the day before, asked for again each minute while in view. */
export default function FeedHealthReport({ session, ended, id }: Props) {
  const [view, setView] = useState<HealthView | null>(null);
  const [problem, setProblem] = useState<string | null>(null);

  useEffect(() => {
    const abort = new AbortController();
    const ask = () => {
      if (document.visibilityState !== "visible") {
        return;
      }
      loadHealth(session.token, id, { signal: abort.signal })
        .then((answer) => {
          setView(answer);
          setProblem(null);
        })
        .catch((e: unknown) => {
          if (abort.signal.aborted) {
            return;
          }
          if (signedOut(e)) {
            ended();
          } else {
            setProblem(e instanceof ApiError ? e.message : "the health report could not be loaded");
          }
        });
    };
    ask();
    const timer = setInterval(ask, 60_000);
    document.addEventListener("visibilitychange", ask);
    return () => {
      clearInterval(timer);
      document.removeEventListener("visibilitychange", ask);
      abort.abort();
    };
  }, [id, session.token, ended]);

  return (
    <section className="health" aria-labelledby="health-heading">
      <h2 id="health-heading">Health</h2>
      <p className="small muted">
        Measured from every snapshot this server has fetched, a day at a time from when the feed started polling.
        Fetches that failed are not in it; the feed&apos;s state above says why the last one did.
      </p>
      {problem && (
        <p className="form-problem" role="alert">
          {problem}
        </p>
      )}
      {view && view.periods.length === 0 && (
        <p className="notice">Nothing measured: the feed is {view.state}. It is measured while it is being polled.</p>
      )}
      {view?.periods.map((period) => {
        const h = period.health;
        const title = period.complete
          ? `The day before: ${when.format(new Date(period.from))} to ${when.format(new Date(period.to))}`
          : `So far: since ${when.format(new Date(period.from))}`;
        return (
          <div className="health-period" key={period.from}>
            <h3>{title}</h3>
            {h.snapshots === 0 ? (
              <p className="muted small">No snapshot was fetched in this period.</p>
            ) : (
              <>
                {h.warnings.length > 0 ? (
                  <ul className="warnings">
                    {h.warnings.map((w) => (
                      <li key={w}>
                        <span aria-hidden="true">▲</span> {w}
                      </li>
                    ))}
                  </ul>
                ) : (
                  <p className="small">
                    <span aria-hidden="true">●</span> Nothing to look into.
                  </p>
                )}
                <table className="health-table">
                  <tbody>
                    {healthRows(h).map((row) => (
                      <tr key={row.label}>
                        <th scope="row">{row.label}</th>
                        <td className="num">{row.value}</td>
                        <td className="muted small">{row.note}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </>
            )}
          </div>
        );
      })}
    </section>
  );
}
