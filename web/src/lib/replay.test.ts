import { describe, expect, it } from "vitest";
import {
  busesAt, cityTime, clock, isDate, MAX_GAP_MS, positionAt, today, trails, windowFor, yesterday, type Replay,
} from "./replay";

const view: Replay = {
  city: "dl", routeId: "R1", from: "2026-12-27T02:30:00Z", to: "2026-12-27T04:30:00Z", truncated: false,
  vehicles: [
    { vehicleId: "A", points: [
      { time: "2026-12-27T02:30:00Z", latitude: 28.0, longitude: 77.0, bearing: null, tripId: "t" },
      { time: "2026-12-27T02:30:10Z", latitude: 28.1, longitude: 77.2, bearing: null, tripId: "t" },
      { time: "2026-12-27T02:40:10Z", latitude: 29.0, longitude: 78.0, bearing: null, tripId: "t" },
    ] },
    { vehicleId: "B", points: [{ time: "2026-12-27T02:35:00Z", latitude: 28.5, longitude: 77.5, bearing: 90, tripId: null }] },
  ],
};
const [a, b] = trails(view) as [ReturnType<typeof trails>[number], ReturnType<typeof trails>[number]];
const t0 = Date.parse("2026-12-27T02:30:00Z");

describe("positionAt", () => {
  it("is on a ping at its time", () => {
    expect(positionAt(a, t0)).toEqual({ longitude: 77.0, latitude: 28.0 });
    expect(positionAt(b, t0 + 5 * 60_000)).toEqual({ longitude: 77.5, latitude: 28.5 });
  });

  it("moves in a straight line between close pings", () => {
    const mid = positionAt(a, t0 + 5_000)!;
    expect(mid.longitude).toBeCloseTo(77.1);
    expect(mid.latitude).toBeCloseTo(28.05);
  });

  it("does not invent a path across a long gap", () => {
    expect(MAX_GAP_MS).toBeLessThan(10 * 60_000);
    expect(positionAt(a, t0 + 60_000)).toBeNull();
    expect(positionAt(a, t0 + 10 * 60_000 + 10_000)).toEqual({ longitude: 78.0, latitude: 29.0 });
  });

  it("shows a bus only between its first and last ping", () => {
    expect(positionAt(a, t0 - 1)).toBeNull();
    expect(positionAt(a, t0 + 11 * 60_000)).toBeNull();
    expect(positionAt({ vehicleId: "none", times: [], points: [] }, t0)).toBeNull();
  });
});

describe("busesAt", () => {
  it("places every bus that can be placed", () => {
    expect(busesAt([a, b], t0 + 5_000).features.map((f) => f.properties.vehicleId)).toEqual(["A"]);
    expect(busesAt([a, b], t0 + 5 * 60_000).features.map((f) => f.properties.vehicleId)).toEqual(["B"]);
  });
});

describe("city time", () => {
  it("turns a city's date and hour into the instant", () => {
    expect(new Date(cityTime("2026-12-27", 8, "Asia/Kolkata")).toISOString()).toBe("2026-12-27T02:30:00.000Z");
    expect(new Date(cityTime("2026-12-27", 0, "UTC")).toISOString()).toBe("2026-12-27T00:00:00.000Z");
  });

  it("follows a zone across a change of clocks", () => {
    // London is on GMT in January and an hour ahead in July.
    expect(new Date(cityTime("2026-01-15", 8, "Europe/London")).toISOString()).toBe("2026-01-15T08:00:00.000Z");
    expect(new Date(cityTime("2026-07-15", 8, "Europe/London")).toISOString()).toBe("2026-07-15T07:00:00.000Z");
  });

  it("asks for two hours from the chosen hour", () => {
    expect(windowFor("2026-12-27", 8, "Asia/Kolkata")).toEqual(
      { from: "2026-12-27T02:30:00.000Z", to: "2026-12-27T04:30:00.000Z" });
  });

  it("knows yesterday by the city's own clock", () => {
    // 20:00 UTC on the 27th is already the 28th in India.
    expect(yesterday(Date.parse("2026-12-27T20:00:00Z"), "Asia/Kolkata")).toBe("2026-12-27");
    expect(yesterday(Date.parse("2026-12-27T20:00:00Z"), "UTC")).toBe("2026-12-26");
    expect(yesterday(Date.parse("2027-01-01T01:00:00Z"), "UTC")).toBe("2026-12-31");
    expect(today(Date.parse("2026-12-27T20:00:00Z"), "Asia/Kolkata")).toBe("2026-12-28");
  });

  it("reads the clock in the city", () => {
    expect(clock(t0 + 75_000, "Asia/Kolkata")).toBe("08:01:15");
  });

  it("checks a date from the address", () => {
    expect(isDate("2026-12-27")).toBe(true);
    expect(isDate("2026-13-45")).toBe(false);
    expect(isDate("yesterday")).toBe(false);
    expect(isDate(null)).toBe(false);
  });
});
