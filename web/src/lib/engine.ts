/** Reading Sediment's counters from /api/engine/stats for the page that shows how RearView works. */

export type EngineStats = {
  at: string;
  filesPerLevel: number[];
  bytesPerLevel: number[];
  tableBytes: number;
  userBytesWritten: number;
  logBytesWritten: number;
  flushBytesWritten: number;
  compactionBytesRead: number;
  compactionBytesWritten: number;
  writeAmplification: number;
  spaceAmplification: number;
  flushes: number;
  compactions: number;
  writesDelayed: number;
  waitsForFlush: number;
  waitsForCompaction: number;
  stallMillis: number;
  tableProbes: number;
  filterSkips: number;
  blockCacheHits: number;
  blockCacheMisses: number;
  blockCacheBytes: number;
  blockCacheCapacity: number;
};

/** How often the page asks again while it is in view. */
export const REFRESH_MS = 5_000;

export type LevelRow = { level: number; files: number; bytes: number; share: number };

/**
 * One row per level, level 0 first, down to the deepest level that holds anything (and at least level 0).
 * {@code share} is the level's size against the largest level, for a bar drawn to a linear scale.
 */
export function levelRows(stats: EngineStats): LevelRow[] {
  let last = 0;
  stats.bytesPerLevel.forEach((bytes, i) => {
    if (bytes > 0 || (stats.filesPerLevel[i] ?? 0) > 0) {
      last = i;
    }
  });
  const largest = Math.max(0, ...stats.bytesPerLevel);
  const rows: LevelRow[] = [];
  for (let level = 0; level <= last; level++) {
    const bytes = stats.bytesPerLevel[level] ?? 0;
    rows.push({ level, files: stats.filesPerLevel[level] ?? 0, bytes, share: largest > 0 ? bytes / largest : 0 });
  }
  return rows;
}

/** Sizes in decimal units, as disks are sold: "950 B", "12.3 kB", "4.56 MB". */
export function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes < 0) {
    return "–";
  }
  const units = ["B", "kB", "MB", "GB", "TB"];
  let value = bytes;
  let unit = 0;
  while (value >= 1000 && unit < units.length - 1) {
    value /= 1000;
    unit++;
  }
  if (unit === 0) {
    return `${Math.round(value)} B`;
  }
  return `${value < 10 ? value.toFixed(2) : value < 100 ? value.toFixed(1) : Math.round(value)} ${units[unit]}`;
}

/** "×4.2"; a dash before there is anything to divide. */
export function formatTimes(ratio: number): string {
  return Number.isFinite(ratio) && ratio > 0 ? `×${ratio.toFixed(ratio < 10 ? 2 : 1)}` : "–";
}

/** The share of table lookups a Bloom filter answered without reading the table, or null before any lookup. */
export function filterRate(stats: EngineStats): number | null {
  return stats.tableProbes > 0 ? stats.filterSkips / stats.tableProbes : null;
}

/** The share of queries' block reads the block cache answered, or null before any read or with the cache off. */
export function cacheRate(stats: EngineStats): number | null {
  const reads = stats.blockCacheHits + stats.blockCacheMisses;
  return reads > 0 && stats.blockCacheCapacity > 0 ? stats.blockCacheHits / reads : null;
}

export function formatPercent(rate: number | null): string {
  return rate === null ? "–" : `${(rate * 100).toFixed(rate >= 0.995 || rate < 0.1 ? 1 : 0)}%`;
}

export function formatCount(n: number): string {
  return n.toLocaleString("en-IN");
}

export function formatMillis(ms: number): string {
  if (ms < 1000) {
    return `${ms} ms`;
  }
  const s = ms / 1000;
  return s < 60 ? `${s.toFixed(1)} s` : `${Math.floor(s / 60)} min ${Math.round(s % 60)} s`;
}

/** What changed between two readings, for "since you opened this page". */
export function changes(first: EngineStats, now: EngineStats): { flushes: number; compactions: number;
    userBytes: number; diskBytes: number } {
  const disk = (s: EngineStats) => s.logBytesWritten + s.flushBytesWritten + s.compactionBytesWritten;
  return {
    flushes: now.flushes - first.flushes,
    compactions: now.compactions - first.compactions,
    userBytes: now.userBytesWritten - first.userBytesWritten,
    diskBytes: disk(now) - disk(first),
  };
}
