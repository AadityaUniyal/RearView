import { describe, expect, it } from "vitest";
import {
  band, bandLabels, BAND_COLOURS, BANDS, cellsFor, colour, formatExcess, formatWait, grid, hourRange, measured,
  period, weekdayName, worstCell, type Cell, type Reliability,
} from "./reliability";

function cell(weekday: Cell["weekday"], hour: number, averageWaitSeconds: number | null, worst = averageWaitSeconds):
    Cell {
  return { weekday, hour, hours: 4, arrivals: 20, averageWaitSeconds, scheduledWaitSeconds: 300,
    excessWaitSeconds: averageWaitSeconds === null ? null : averageWaitSeconds - 300,
    worstWeekWaitSeconds: worst, longestGapSeconds: 1800 };
}

const view: Reliability = {
  city: "dl", routeId: "R1", stopId: "S1", timezone: "Asia/Kolkata", weeks: 4,
  from: "2026-11-30T18:30:00Z", to: "2026-12-28T18:30:00Z",
  directions: [
    { directionId: 0, cells: [cell("MONDAY", 8, 420)] },
    { directionId: null, cells: [cell("SUNDAY", 23, 900)] },
  ],
};

describe("cellsFor", () => {
  it("takes the chosen direction's cells, and none for a direction with no hours", () => {
    expect(cellsFor(view, 0).map((c) => c.hour)).toEqual([8]);
    expect(cellsFor(view, null).map((c) => c.weekday)).toEqual(["SUNDAY"]);
    expect(cellsFor(view, 1)).toEqual([]);
  });
});

describe("grid", () => {
  it("places each cell by weekday, Monday first, and hour", () => {
    const g = grid([cell("MONDAY", 8, 420), cell("SUNDAY", 23, 900)]);
    expect(g).toHaveLength(7);
    expect(g[0]).toHaveLength(24);
    expect(g[0]![8]?.averageWaitSeconds).toBe(420);
    expect(g[6]![23]?.averageWaitSeconds).toBe(900);
    expect(g[3]![12]).toBeNull();
  });

  it("drops cells it cannot place", () => {
    const odd = { ...cell("MONDAY", 25, 60) };
    expect(grid([odd]).flat().every((c) => c === null)).toBe(true);
  });
});

describe("bands", () => {
  it("puts each wait in its band, longer waits darker", () => {
    expect(band(0)).toBe(0);
    expect(band(4 * 60 + 59)).toBe(0);
    expect(band(5 * 60)).toBe(1);
    expect(band(19 * 60)).toBe(2);
    expect(band(25 * 60)).toBe(3);
    expect(band(30 * 60)).toBe(4);
    expect(band(3 * 3600)).toBe(4);
    expect(BAND_COLOURS).toHaveLength(BANDS.length + 1);
    expect(colour(3 * 3600)).toBe(BAND_COLOURS.at(-1));
  });

  it("gives nothing measured no shade at all", () => {
    expect(band(null)).toBeNull();
    expect(band(NaN)).toBeNull();
    expect(colour(null)).toBeNull();
  });

  it("names every band in the key", () => {
    expect(bandLabels()).toEqual(["under 5 min", "5–10 min", "10–20 min", "20–30 min", "30 min or more"]);
  });

  it("reads the typical or the worst week's wait", () => {
    const c = cell("MONDAY", 8, 420, 1500);
    expect(measured(c, "typical")).toBe(420);
    expect(measured(c, "worst")).toBe(1500);
    expect(measured(null, "worst")).toBeNull();
  });
});

describe("words", () => {
  it("says waits as people do", () => {
    expect(formatWait(20)).toBe("under 1 min");
    expect(formatWait(7 * 60 + 10)).toBe("7 min");
    expect(formatWait(3600)).toBe("1 h");
    expect(formatWait(65 * 60)).toBe("1 h 5 min");
    expect(formatWait(null)).toBe("not measured");
  });

  it("compares with the timetable either way", () => {
    expect(formatExcess(240)).toBe("4 min longer than timetabled");
    expect(formatExcess(-120)).toBe("2 min shorter than timetabled");
    expect(formatExcess(10)).toBe("as timetabled");
    expect(formatExcess(null)).toBe("no timetable to compare with");
  });

  it("names days and hours", () => {
    expect(weekdayName("WEDNESDAY")).toBe("Wednesday");
    expect(weekdayName("WEDNESDAY", "short")).toBe("Wed");
    expect(hourRange(8)).toBe("08:00–09:00");
    expect(hourRange(23)).toBe("23:00–00:00");
  });

  it("names the period in the city's own dates", () => {
    // 18:30 UTC is midnight in India, so these are 1 Dec to 28 Dec there.
    expect(period(view)).toBe("1 Dec – 28 Dec 2026");
    expect(period({ ...view, from: null, to: null })).toBeNull();
  });
});

describe("worstCell", () => {
  it("finds the longest typical wait, the earlier one on a tie", () => {
    const a = cell("MONDAY", 8, 900);
    const b = cell("TUESDAY", 8, 900);
    expect(worstCell([cell("MONDAY", 7, 300), a, b, cell("FRIDAY", 1, null)])).toBe(a);
    expect(worstCell([cell("FRIDAY", 1, null)])).toBeNull();
  });
});
