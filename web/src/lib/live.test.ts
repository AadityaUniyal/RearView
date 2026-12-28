import { describe, expect, it } from "vitest";
import { FRESH_SECONDS, liveBuses, liveSummary, type Live, type LiveVehicle } from "./live";

function bus(vehicleId: string, ageSeconds: number, latitude = 28.6, longitude = 77.2): LiveVehicle {
  return { vehicleId, time: "2026-12-28T08:00:00Z", ageSeconds, latitude, longitude, bearing: null, speed: null,
    routeId: "R1", tripId: null };
}

const view = (vehicles: LiveVehicle[]): Live =>
  ({ city: "dl", at: "2026-12-28T08:00:10Z", maxAgeSeconds: 300, routeId: null, vehicles });

describe("liveBuses", () => {
  it("marks positions older than a minute and a half as stale", () => {
    const points = liveBuses(view([bus("A", 5), bus("B", FRESH_SECONDS + 1)]));
    expect(points.features.map((f) => [f.properties.vehicleId, f.properties.fresh])).toEqual([["A", true], ["B", false]]);
    expect(points.features[0]?.geometry.coordinates).toEqual([77.2, 28.6]);
  });

  it("leaves off a bus with no real position", () => {
    expect(liveBuses(view([bus("zero", 5, 0, 0), bus("nan", 5, NaN, 77)])).features).toHaveLength(0);
  });
});

describe("liveSummary", () => {
  it("counts the buses over the window", () => {
    expect(liveSummary(view([bus("A", 5), bus("B", 9)]))).toBe("2 buses in the last 5 minutes");
    expect(liveSummary(view([bus("A", 5)]))).toBe("1 bus in the last 5 minutes");
    expect(liveSummary(view([]))).toBe("No bus reported its position in the last 5 minutes");
  });
});
