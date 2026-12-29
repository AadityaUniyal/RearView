"use client";

import { useEffect, useRef, useState } from "react";
import { ApiError, engineStats } from "../lib/api";
import {
  cacheRate, changes, filterRate, formatBytes, formatCount, formatMillis, formatPercent, formatTimes, levelRows, REFRESH_MS,
  type EngineStats,
} from "../lib/engine";

type State =
  | { kind: "loading" }
  | { kind: "memory" }
  | { kind: "problem"; message: string }
  | { kind: "ready"; first: EngineStats; now: EngineStats };

/** Sediment's own counters, asked for again every few seconds while the page is in view. */
export default function EngineStatsView() {
  const [state, setState] = useState<State>({ kind: "loading" });
  const first = useRef<EngineStats | null>(null);

  useEffect(() => {
    let abort = new AbortController();
    let stopped = false;
    const ask = () => {
      if (stopped || document.visibilityState !== "visible") {
        return;
      }
      abort.abort();
      abort = new AbortController();
      engineStats({ signal: abort.signal })
        .then((now) => {
          first.current ??= now;
          setState({ kind: "ready", first: first.current, now });
        })
        .catch((e: unknown) => {
          if (abort.signal.aborted) {
            return;
          }
          if (e instanceof ApiError && e.status === 404) {
            stopped = true;
            setState({ kind: "memory" });
          } else {
            setState({ kind: "problem", message: e instanceof ApiError ? e.message : "the figures could not be loaded" });
          }
        });
    };
    ask();
    const timer = setInterval(ask, REFRESH_MS);
    document.addEventListener("visibilitychange", ask);
    return () => {
      clearInterval(timer);
      document.removeEventListener("visibilitychange", ask);
      abort.abort();
    };
  }, []);

  if (state.kind === "loading") {
    return <p className="muted">Asking the engine…</p>;
  }
  if (state.kind === "memory") {
    return (
      <p className="notice">
        This server keeps its data in memory, so there is no engine to show. Started with <code>--store</code>, it
        keeps everything in Sediment and this page fills in.
      </p>
    );
  }
  if (state.kind === "problem") {
    return (
      <p className="notice" role="alert">
        Sorry, {state.message}. The page tries again every few seconds.
      </p>
    );
  }

  const { now } = state;
  const rows = levelRows(now);
  const since = changes(state.first, now);
  const rate = filterRate(now);
  const cached = cacheRate(now);
  const at = new Date(now.at).toLocaleTimeString("en-GB", { hourCycle: "h23" });

  return (
    <div className="engine">
      <p className="muted small">
        Counted since the engine was opened; as of {at}, refreshed every {REFRESH_MS / 1000} seconds.
      </p>

      <section aria-labelledby="levels">
        <h2 id="levels">Levels</h2>
        <p className="small muted">
          New data lands in level 0 as whole files flushed from memory. Compaction merges files into the next level
          down; each level may hold several times more than the one above it, and below level 0 a key is in at most
          one file per level.
        </p>
        <table className="levels">
          <thead>
            <tr>
              <th scope="col">Level</th>
              <th scope="col" className="num">Files</th>
              <th scope="col" className="num">Size</th>
              <th scope="col"><span className="visually-hidden">Size against the largest level</span></th>
            </tr>
          </thead>
          <tbody>
            {rows.map((row) => (
              <tr key={row.level}>
                <th scope="row">L{row.level}</th>
                <td className="num">{formatCount(row.files)}</td>
                <td className="num">{formatBytes(row.bytes)}</td>
                <td className="bar-cell" aria-hidden="true">
                  {row.share > 0 && <span className="bar" style={{ width: `${Math.max(row.share * 100, 1)}%` }} />}
                </td>
              </tr>
            ))}
          </tbody>
          <tfoot>
            <tr>
              <th scope="row">All</th>
              <td className="num">{formatCount(rows.reduce((sum, row) => sum + row.files, 0))}</td>
              <td className="num">{formatBytes(now.tableBytes)}</td>
              <td />
            </tr>
          </tfoot>
        </table>
      </section>

      <section aria-labelledby="costs">
        <h2 id="costs">What it costs</h2>
        <dl className="figures">
          <Figure term="Write amplification" value={formatTimes(now.writeAmplification)}>
            Bytes written to disk (log, flushes and compactions) for each byte of pings handed to the engine.{" "}
            {formatBytes(now.userBytesWritten)} in, {formatBytes(now.logBytesWritten + now.flushBytesWritten +
              now.compactionBytesWritten)} written.
          </Figure>
          <Figure term="Space amplification" value={formatTimes(now.spaceAmplification)}>
            Bytes in all tables for each byte in the deepest level. Once that level fills it holds most of the data
            and this falls toward ×1; the rest is data on its way down, older copies of keys among it.
          </Figure>
          <Figure term="Files a Bloom filter skipped" value={formatPercent(rate)}>
            Of {formatCount(now.tableProbes)} table files a lookup had to consider, {formatCount(now.filterSkips)} were
            ruled out without reading them.
          </Figure>
          <Figure term="Block reads answered from memory" value={formatPercent(cached)}>
            {now.blockCacheCapacity > 0 ? (
              <>
                Of {formatCount(now.blockCacheHits + now.blockCacheMisses)} data blocks lookups and scans needed,{" "}
                {formatCount(now.blockCacheHits)} were already in the block cache, so no file was read or checked.
                It holds {formatBytes(now.blockCacheBytes)} of its {formatBytes(now.blockCacheCapacity)}.
              </>
            ) : (
              <>The block cache is off, so every data block is read from its file.</>
            )}
          </Figure>
          <Figure term="Writes held back" value={formatCount(now.writesDelayed + now.waitsForFlush +
            now.waitsForCompaction)}>
            Slowed or paused so flushing and compaction could keep up: {formatMillis(now.stallMillis)} in all.
          </Figure>
        </dl>
      </section>

      <section aria-labelledby="work">
        <h2 id="work">Background work</h2>
        <dl className="figures">
          <Figure term="Flushes" value={formatCount(now.flushes)}>
            {formatBytes(now.flushBytesWritten)} written from memory to level 0.
          </Figure>
          <Figure term="Compactions" value={formatCount(now.compactions)}>
            {formatBytes(now.compactionBytesRead)} read and {formatBytes(now.compactionBytesWritten)} written.
          </Figure>
        </dl>
        <p className="small muted">
          Since you opened this page: {formatCount(since.flushes)} {since.flushes === 1 ? "flush" : "flushes"},{" "}
          {formatCount(since.compactions)} {since.compactions === 1 ? "compaction" : "compactions"},{" "}
          {formatBytes(since.userBytes)} of pings in and {formatBytes(since.diskBytes)} written to disk.
        </p>
      </section>
    </div>
  );
}

function Figure({ term, value, children }: { term: string; value: string; children: React.ReactNode }) {
  return (
    <div className="figure">
      <dt>{term}</dt>
      <dd className="figure-value">{value}</dd>
      <dd className="figure-note">{children}</dd>
    </div>
  );
}
