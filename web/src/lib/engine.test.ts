import { describe, expect, it } from "vitest";
import {
  cacheRate, changes, filterRate, formatBytes, formatMillis, formatPercent, formatTimes, levelRows, type EngineStats,
} from "./engine";

const stats: EngineStats = {
  at: "2026-12-28T20:00:00Z", filesPerLevel: [3, 0, 4, 0, 0, 0, 0], bytesPerLevel: [6_000_000, 0, 24_000_000, 0, 0, 0, 0],
  tableBytes: 30_000_000, userBytesWritten: 10_000_000, logBytesWritten: 10_500_000, flushBytesWritten: 9_000_000,
  compactionBytesRead: 20_000_000, compactionBytesWritten: 18_000_000, writeAmplification: 3.75,
  spaceAmplification: 1.25, flushes: 5, compactions: 2, writesDelayed: 0, waitsForFlush: 0, waitsForCompaction: 0,
  stallMillis: 0, tableProbes: 400, filterSkips: 380, blockCacheHits: 90, blockCacheMisses: 10,
  blockCacheBytes: 4_000_000, blockCacheCapacity: 8_388_608,
};

describe("levelRows", () => {
  it("lists levels down to the deepest that holds anything, sized against the largest", () => {
    expect(levelRows(stats)).toEqual([
      { level: 0, files: 3, bytes: 6_000_000, share: 0.25 },
      { level: 1, files: 0, bytes: 0, share: 0 },
      { level: 2, files: 4, bytes: 24_000_000, share: 1 },
    ]);
  });

  it("shows level 0 even when the engine is empty", () => {
    const empty = { ...stats, filesPerLevel: [0, 0], bytesPerLevel: [0, 0] };
    expect(levelRows(empty)).toEqual([{ level: 0, files: 0, bytes: 0, share: 0 }]);
  });
});

describe("formats", () => {
  it("writes sizes in decimal units", () => {
    expect(formatBytes(950)).toBe("950 B");
    expect(formatBytes(12_300)).toBe("12.3 kB");
    expect(formatBytes(4_560_000)).toBe("4.56 MB");
    expect(formatBytes(250_000_000_000)).toBe("250 GB");
    expect(formatBytes(-1)).toBe("–");
  });

  it("writes ratios, rates and times", () => {
    expect(formatTimes(3.75)).toBe("×3.75");
    expect(formatTimes(12.34)).toBe("×12.3");
    expect(formatTimes(0)).toBe("–");
    expect(formatTimes(NaN)).toBe("–");
    expect(formatPercent(0.95)).toBe("95%");
    expect(formatPercent(0.999)).toBe("99.9%");
    expect(formatPercent(null)).toBe("–");
    expect(formatMillis(250)).toBe("250 ms");
    expect(formatMillis(4200)).toBe("4.2 s");
    expect(formatMillis(125_000)).toBe("2 min 5 s");
  });
});

describe("cacheRate", () => {
  it("is the share of block reads the cache answered, once there are any and the cache is on", () => {
    expect(cacheRate(stats)).toBe(0.9);
    expect(cacheRate({ ...stats, blockCacheHits: 0, blockCacheMisses: 0 })).toBeNull();
    expect(cacheRate({ ...stats, blockCacheHits: 0, blockCacheCapacity: 0, blockCacheBytes: 0 })).toBeNull();
  });
});

describe("filterRate", () => {
  it("is the share of lookups the filters answered, once there are any", () => {
    expect(filterRate(stats)).toBe(0.95);
    expect(filterRate({ ...stats, tableProbes: 0, filterSkips: 0 })).toBeNull();
  });
});

describe("changes", () => {
  it("counts what happened between two readings", () => {
    const later = { ...stats, flushes: 7, compactions: 3, userBytesWritten: 11_000_000, logBytesWritten: 11_600_000 };
    expect(changes(stats, later)).toEqual({ flushes: 2, compactions: 1, userBytes: 1_000_000, diskBytes: 1_100_000 });
  });
});
