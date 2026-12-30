import { describe, expect, it } from "vitest";
import { arrivalQuery, cityClock, clockTime, dayTypeOf, parseArrival } from "./stop";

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
