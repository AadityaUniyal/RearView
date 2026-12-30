import { describe, expect, it } from "vitest";
import type { Cell, Reliability, Weekday } from "./reliability";
import { arrivalQuery, cityClock, clockTime, dayTypeOf, inBatches, parseArrival, usualWait, waitLines,
  type StopRoute } from "./stop";

function cell(weekday: Weekday, hour: number, averageWaitSeconds: number | null, hours = 4): Cell {
  return { weekday, hour, hours, arrivals: 10, averageWaitSeconds, scheduledWaitSeconds: null,
    excessWaitSeconds: null, worstWeekWaitSeconds: null, longestGapSeconds: null };
}

describe("dayTypeOf", () => {
  it("puts Saturday and Sunday in the weekend", () => {
    expect(dayTypeOf("FRIDAY")).toBe("weekday");
    expect(dayTypeOf("SATURDAY")).toBe("weekend");
    expect(dayTypeOf("SUNDAY")).toBe("weekend");
  });
});

describe("cityClock", () => {
  it("reads the day and time on the city's clocks", () => {
    // 03:10 UTC on Monday 28 December 2026 is 08:40 in India.
    expect(cityClock(Date.UTC(2026, 11, 28, 3, 10), "Asia/Kolkata")).toEqual({ weekday: "MONDAY", hour: 8,
      minute: 40 });
    // 20:00 UTC on Friday is already Saturday in India.
    expect(cityClock(Date.UTC(2026, 11, 25, 20, 0), "Asia/Kolkata").weekday).toBe("SATURDAY");
  });
});

describe("usualWait", () => {
  it("weighs each day's average by the hours measured", () => {
    const cells = [cell("MONDAY", 8, 600, 3), cell("TUESDAY", 8, 1200, 1), cell("SATURDAY", 8, 60),
      cell("MONDAY", 9, 60)];
    expect(usualWait(cells, 8, "weekday")).toEqual({ seconds: 750, hours: 4 });
    expect(usualWait(cells, 8, "weekend")).toEqual({ seconds: 60, hours: 4 });
  });

  it("is null when nothing was measured in that hour", () => {
    expect(usualWait([cell("MONDAY", 8, null), cell("MONDAY", 8, 300, 0)], 8, "weekday")).toBeNull();
    expect(usualWait([], 8, "weekday")).toBeNull();
  });
});

describe("waitLines", () => {
  const route: StopRoute = { id: "R2", name: "2", shortName: "2", longName: "", type: 3, headings: [
    { directionId: 0, headsign: "To Mehrauli" }, { directionId: 1, headsign: "To ISBT" }] };
  const view = { directions: [{ directionId: 0, cells: [cell("MONDAY", 8, 300)] }] } as unknown as Reliability;

  it("gives one line per heading, unmeasured where the figures hold none", () => {
    expect(waitLines(route, view, 8, "weekday")).toEqual([
      { directionId: 0, headsign: "To Mehrauli", wait: { seconds: 300, hours: 4 } },
      { directionId: 1, headsign: "To ISBT", wait: null }]);
  });

  it("falls back to the measured directions when the timetable gives no heading here", () => {
    expect(waitLines({ ...route, headings: [] }, view, 8, "weekday")).toEqual([
      { directionId: 0, headsign: "", wait: { seconds: 300, hours: 4 } }]);
  });
});

describe("inBatches", () => {
  it("keeps the order and never runs more than the limit at once", async () => {
    let running = 0;
    let most = 0;
    const out = await inBatches([5, 1, 3, 2, 4], 2, async (n) => {
      running++;
      most = Math.max(most, running);
      await new Promise((r) => setTimeout(r, n));
      running--;
      return n * 10;
    });
    expect(out).toEqual([50, 10, 30, 20, 40]);
    expect(most).toBe(2);
  });

  it("copes with nothing to do", async () => {
    expect(await inBatches([], 4, async (n: number) => n)).toEqual([]);
  });
});

describe("parseArrival and arrivalQuery", () => {
  it("read and write the arrival in the address", () => {
    expect(parseArrival("08:40", "weekday")).toEqual({ hour: 8, minute: 40, dayType: "weekday" });
    expect(arrivalQuery({ hour: 8, minute: 5, dayType: "weekend" })).toBe("at=08%3A05&day=weekend");
    const back = new URLSearchParams(arrivalQuery({ hour: 23, minute: 59, dayType: "weekday" }));
    expect(parseArrival(back.get("at"), back.get("day"))).toEqual({ hour: 23, minute: 59, dayType: "weekday" });
  });

  it("refuses an arrival that cannot be, so the page uses now", () => {
    for (const [at, day] of [[null, null], ["24:00", "weekday"], ["8:40", "weekday"], ["08:60", "weekday"],
      ["08:40", "holiday"], ["08:40", null], ["08:40x", "weekday"]] as const) {
      expect(parseArrival(at, day)).toBeNull();
    }
  });

  it("shows the time as a clock does", () => {
    expect(clockTime({ hour: 8, minute: 5, dayType: "weekday" })).toBe("08:05");
  });
});
