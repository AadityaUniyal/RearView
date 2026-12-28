import { describe, expect, it } from "vitest";
import type { Direction, Route, Stop } from "./api";
import {
  directionIndex, directionName, matchingRoutes, placed, routeDetail, routeLine, stopPoints, stopsBounds,
} from "./routes";

function route(name: string, longName = ""): Route {
  return { id: "R" + name, name, shortName: name, longName, type: 3 };
}

function stop(id: string, latitude: number, longitude: number, name = id): Stop {
  return { id, name, latitude, longitude };
}

const all = [route("5", "Mehrauli – ISBT"), route("105"), route("534", "Anand Vihar – Mehrauli"), route("ring")];

describe("matchingRoutes", () => {
  it("puts routes whose number starts with what was typed first", () => {
    expect(matchingRoutes(all, "5").map((r) => r.name)).toEqual(["5", "534", "105"]);
  });

  it("finds a route by a place on its long name", () => {
    expect(matchingRoutes(all, "mehrauli").map((r) => r.name)).toEqual(["5", "534"]);
  });

  it("lists everything until something is typed", () => {
    expect(matchingRoutes(all, " ")).toBe(all);
  });
});

describe("routeDetail", () => {
  it("shows the long name only when it says more", () => {
    expect(routeDetail(route("5", "Mehrauli – ISBT"))).toBe("Mehrauli – ISBT");
    expect(routeDetail({ ...route("x"), name: "Ring Road", longName: "Ring Road" })).toBe("");
  });
});

describe("directionName", () => {
  const stops = [stop("a", 28.5, 77.1, "Mehrauli"), stop("b", 28.6, 77.2, "ISBT")];

  it("names a direction by where it goes", () => {
    expect(directionName({ directionId: 0, headsign: " ISBT ", stops }, 0)).toBe("To ISBT");
    expect(directionName({ directionId: 1, headsign: "", stops }, 1)).toBe("To ISBT");
  });

  it("falls back on its number when it has no stops", () => {
    expect(directionName({ directionId: 1, headsign: "", stops: [] }, 1)).toBe("Direction 1");
    expect(directionName({ directionId: null, headsign: "", stops: [] }, 0)).toBe("Way 1");
  });
});

describe("places", () => {
  const stops = [stop("a", 28.5, 77.3), stop("zero", 0, 0), stop("b", 28.7, 77.1), stop("bad", NaN, 77)];

  it("leaves out stops without a real place", () => {
    expect(stops.filter(placed).map((s) => s.id)).toEqual(["a", "b"]);
    expect(stopsBounds(stops)).toEqual([77.1, 28.5, 77.3, 28.7]);
    expect(stopsBounds([stop("zero", 0, 0)])).toBeNull();
  });

  it("draws the line through the stops in order", () => {
    const line = routeLine({ directionId: 0, headsign: "", stops });
    expect(line.features[0]?.geometry.coordinates).toEqual([[77.3, 28.5], [77.1, 28.7]]);
    expect(routeLine({ directionId: 0, headsign: "", stops: [stops[0]!] }).features).toHaveLength(0);
  });

  it("marks the chosen stop", () => {
    const points = stopPoints({ directionId: 0, headsign: "", stops }, "b");
    expect(points.features.map((f) => [f.properties.id, f.properties.selected])).toEqual([["a", false], ["b", true]]);
  });
});

describe("directionIndex", () => {
  const out: Direction = { directionId: 0, headsign: "Out", stops: [stop("a", 1, 1), stop("shared", 2, 2)] };
  const back: Direction = { directionId: 1, headsign: "Back", stops: [stop("shared", 2, 2), stop("z", 3, 3)] };

  it("shows the direction that holds the chosen stop", () => {
    expect(directionIndex([out, back], 0, "z")).toBe(1);
    expect(directionIndex([out, back], 1, "a")).toBe(0);
  });

  it("keeps the asked-for direction when the stop is on both, or none is chosen", () => {
    expect(directionIndex([out, back], 1, "shared")).toBe(1);
    expect(directionIndex([out, back], 1, null)).toBe(1);
  });

  it("starts at the first direction when asked for one that does not exist", () => {
    expect(directionIndex([out, back], 7, null)).toBe(0);
    expect(directionIndex([out, back], -1, "unknown")).toBe(0);
  });
});
