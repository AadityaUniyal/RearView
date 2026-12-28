"use client";

import { useEffect, useState } from "react";
import { ApiError, reliability as loadReliability } from "../lib/api";
import {
  bandLabels, BAND_COLOURS, cellsFor, colour, formatExcess, formatWait, grid, hourRange, measured, period,
  WEEK_CHOICES, WEEKDAYS, weekdayName, worstCell, type Cell, type Measure, type Reliability,
} from "../lib/reliability";

type Props = { city: string; routeId: string; stopId: string; directionId: number | null };

type State = { kind: "loading" } | { kind: "failed"; message: string } | { kind: "ready"; view: Reliability };

const MEASURES: { id: Measure; label: string; help: string }[] = [
  { id: "typical", label: "Typical wait", help: "how long someone who turns up at a random moment waits, on average" },
  { id: "worst", label: "Worst week", help: "the same, in that hour's worst week" },
];

/** How long people waited at one stop, by weekday and hour, as a heatmap with a readout and a table. */
export default function WaitHeatmap({ city, routeId, stopId, directionId }: Props) {
  const [weeks, setWeeks] = useState<number>(4);
  const [measure, setMeasure] = useState<Measure>("typical");
  const [state, setState] = useState<State>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);
  const [hovered, setHovered] = useState<Cell | null>(null);
  const [pinned, setPinned] = useState<Cell | null>(null);

  useEffect(() => {
    const abort = new AbortController();
    setState({ kind: "loading" });
    setPinned(null);
    loadReliability(city, routeId, stopId, weeks, { signal: abort.signal })
      .then((view) => setState({ kind: "ready", view }))
      .catch((e: unknown) => {
        if (!abort.signal.aborted) {
          setState({ kind: "failed", message: e instanceof ApiError ? e.message : "the figures could not be loaded" });
        }
      });
    return () => abort.abort();
  }, [city, routeId, stopId, weeks, attempt]);

  const controls = (
    <div className="heat-controls">
      <div className="toggle" role="group" aria-label="What to show">
        {MEASURES.map((m) => (
          <button key={m.id} type="button" aria-pressed={measure === m.id} onClick={() => setMeasure(m.id)}>
            {m.label}
          </button>
        ))}
      </div>
      <label className="weeks">
        <span>Over</span>
        <select value={weeks} onChange={(e) => setWeeks(Number(e.target.value))}>
          {WEEK_CHOICES.map((w) => (
            <option key={w} value={w}>
              {w === 1 ? "the last week" : `the last ${w} weeks`}
            </option>
          ))}
        </select>
      </label>
      <p className="muted small measure-help">
        {MEASURES.find((m) => m.id === measure)!.label}: {MEASURES.find((m) => m.id === measure)!.help}.
      </p>
    </div>
  );

  if (state.kind === "loading") {
    return (
      <section className="heat" aria-busy="true">
        {controls}
        <p className="muted">Loading the waits…</p>
      </section>
    );
  }
  if (state.kind === "failed") {
    return (
      <section className="heat">
        {controls}
        <div className="problem" role="alert">
          <p>The waits could not be loaded: {state.message}.</p>
          <button type="button" onClick={() => setAttempt((n) => n + 1)}>
            Try again
          </button>
        </div>
      </section>
    );
  }

  const view = state.view;
  const cells = cellsFor(view, directionId);
  const covered = period(view);
  if (!covered) {
    return (
      <section className="heat">
        {controls}
        <p className="muted">No hour has been finished for this city yet. Figures appear once the first hour of
          its feed is over.</p>
      </section>
    );
  }
  const rows = grid(cells);
  const worst = worstCell(cells);
  const shown = pinned ?? hovered ?? worst;
  const zone = view.timezone.replace(/_/g, " ");
  const label = worst
    ? `Waits at this stop by weekday and hour over ${covered}. Longest typical wait: ${weekdayName(worst.weekday)} `
      + `${hourRange(worst.hour)}, ${formatWait(worst.averageWaitSeconds)}. The same figures are in the table below.`
    : `No bus was seen at this stop going this way over ${covered}.`;

  return (
    <section className="heat">
      {controls}
      <p className="muted small">
        {covered} · hours in {zone} time
      </p>
      {cells.length === 0 ? (
        <p className="muted">No bus was seen at this stop going this way in these weeks.</p>
      ) : (
        <>
          <div className="heatmap" role="img" aria-label={label} onMouseLeave={() => setHovered(null)}>
            <span />
            {WEEKDAYS.map((d) => (
              <span key={d} className="heat-day">
                {weekdayName(d, "short")}
              </span>
            ))}
            {Array.from({ length: 24 }, (_, hour) => (
              <Row key={hour} hour={hour} cells={rows.map((day) => day[hour] ?? null)} measure={measure}
                active={shown} onHover={setHovered}
                onPick={(c) => setPinned((p) => (p && c && p.weekday === c.weekday && p.hour === c.hour ? null : c))} />
            ))}
          </div>
          <Key />
          {shown && <Readout cell={shown} pinned={pinned !== null} weeks={view.weeks} />}
          <details className="table-view">
            <summary>Show as a table</summary>
            <table>
              <thead>
                <tr>
                  <th scope="col">Day</th>
                  <th scope="col">Hour</th>
                  <th scope="col">Typical wait</th>
                  <th scope="col">Worst week</th>
                  <th scope="col">Longest gap</th>
                  <th scope="col">Against the timetable</th>
                  <th scope="col">Buses</th>
                </tr>
              </thead>
              <tbody>
                {cells.map((c) => (
                  <tr key={`${c.weekday}-${c.hour}`}>
                    <td>{weekdayName(c.weekday, "short")}</td>
                    <td>{hourRange(c.hour)}</td>
                    <td>{formatWait(c.averageWaitSeconds)}</td>
                    <td>{formatWait(c.worstWeekWaitSeconds)}</td>
                    <td>{formatWait(c.longestGapSeconds)}</td>
                    <td>{formatExcess(c.excessWaitSeconds)}</td>
                    <td>{c.arrivals}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </details>
        </>
      )}
    </section>
  );
}

function Row({ hour, cells, measure, active, onHover, onPick }: {
  hour: number;
  cells: (Cell | null)[];
  measure: Measure;
  active: Cell | null;
  onHover: (c: Cell | null) => void;
  onPick: (c: Cell | null) => void;
}) {
  return (
    <>
      <span className="heat-hour">{hour % 3 === 0 ? String(hour).padStart(2, "0") + ":00" : ""}</span>
      {cells.map((c, day) => {
        const fill = colour(measured(c, measure));
        const isActive = c !== null && active !== null && c.weekday === active.weekday && c.hour === active.hour;
        return (
          <span key={day} className={`heat-cell${fill ? "" : " heat-empty"}${isActive ? " heat-active" : ""}`}
            style={fill ? { background: fill } : undefined}
            onMouseEnter={() => onHover(c)} onClick={() => onPick(c)} />
        );
      })}
    </>
  );
}

function Key() {
  const labels = bandLabels();
  return (
    <ul className="heat-key" aria-label="Key">
      {BAND_COLOURS.map((c, i) => (
        <li key={c}>
          <span className="swatch" style={{ background: c }} />
          {labels[i]}
        </li>
      ))}
      <li>
        <span className="swatch heat-empty" />
        nothing measured
      </li>
    </ul>
  );
}

function Readout({ cell, pinned, weeks }: { cell: Cell; pinned: boolean; weeks: number }) {
  return (
    <div className="readout" aria-live="polite">
      <p className="readout-when">
        {weekdayName(cell.weekday)}s, {hourRange(cell.hour)}
        {pinned ? " (pinned; tap again to let go)" : ""}
      </p>
      <dl>
        <dt>Typical wait</dt>
        <dd>{formatWait(cell.averageWaitSeconds)}</dd>
        <dt>Worst week</dt>
        <dd>{formatWait(cell.worstWeekWaitSeconds)}</dd>
        <dt>Longest gap</dt>
        <dd>{formatWait(cell.longestGapSeconds)}</dd>
        <dt>Timetable</dt>
        <dd>{formatExcess(cell.excessWaitSeconds)}</dd>
        <dt>Seen</dt>
        <dd>
          {cell.arrivals} {cell.arrivals === 1 ? "bus" : "buses"} over {cell.hours} of {weeks}{" "}
          {weeks === 1 ? "week" : "weeks"}
        </dd>
      </dl>
    </div>
  );
}
